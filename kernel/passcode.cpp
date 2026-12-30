// SPDX-License-Identifier: GPL-3.0-or-later

#include "passcode.h"

#include <fcntl.h>
#include <pthread.h>
#include <sys/stat.h>
#include <unistd.h>

#include <atomic>
#include <cerrno>
#include <ctime>
#include <mutex>
#include <new>
#include <string>

#include "aks.h"
#include "ipc.h"
#include "log.h"
#include "shm.h"
#include "signals.h"

namespace idroid::passcode {
namespace {

struct Shared {
  shm::Lock lock;
  std::atomic<uint32_t> generation{0};  // counts changes: a process with clients waits on it
  bool allowed = false, set = false, locked = false;
  Record record;
};
Shared* g_shared = nullptr;
std::string g_file, g_state_file;  // set before the first fork

uint64_t now() { return static_cast<uint64_t>(time(nullptr)); }

// Replaces the file whole, or leaves the old one.
bool save(const Record& r) {
  const std::string fresh = g_file + ".new";
  const int fd = open(fresh.c_str(), O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
  if (fd < 0) return false;
  const bool written = write(fd, &r, sizeof r) == static_cast<ssize_t>(sizeof r) && fsync(fd) == 0;
  if (close(fd) != 0 || !written || rename(fresh.c_str(), g_file.c_str()) != 0) {
    unlink(fresh.c_str());
    return false;
  }
  return aks::key_store::fsync_dir(aks::key_store::parent_dir_of(g_file.c_str()));
}

// passcode.state, for the app. Best effort: it decides nothing.
void tell_app_locked() {
  const int fd = open(g_state_file.c_str(), O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
  if (fd < 0) return;
  const char state = g_shared->set && g_shared->locked ? '1' : '0';
  if (write(fd, &state, 1) != 1) logf("ikernel: passcode.state cannot be written (errno %d)", errno);
  close(fd);
}

// After a change, with the lock held.
void changed_locked() {
  tell_app_locked();
  g_shared->generation.fetch_add(1, std::memory_order_release);
}

constexpr uint32_t kOSNotificationMessageID = 53;
constexpr uint32_t kIOServiceMessageNotificationType = 160;
// AppleKeyStore's message to its clients that the lock state is another: SpringBoard's keybag
// (MKBEventsRegister) and UserEventAgent, which posts com.apple.mobile.keybagd.lock_status.
constexpr uint32_t kLockStateChanged = 0xe3ffd00d;

struct __attribute__((packed)) InterestBody {
  uint32_t content_size, notification_type;
  uint64_t refs[8];
  uint32_t message;
  uint64_t argument;
};

struct Client {
  uint64_t notifier;
  uint32_t generation;
  uint64_t refs[8];
};
std::mutex g_clients_lock;
std::vector<Client> g_clients;
bool g_watching = false;

void* watch_main(void* arg) {
  uint32_t seen = static_cast<uint32_t>(reinterpret_cast<uintptr_t>(arg));
  while (true) {
    shm::wait(&g_shared->generation, seen, -1);
    std::lock_guard<std::mutex> hold(g_clients_lock);
    const uint32_t now = g_shared->generation.load(std::memory_order_acquire);
    if (now == seen) continue;
    seen = now;
    std::erase_if(g_clients, [&](Client& c) {
      if (c.generation == now) return false;
      c.generation = now;
      InterestBody body{};
      body.content_size = sizeof body.message + sizeof body.argument;
      body.notification_type = kIOServiceMessageNotificationType;
      memcpy(body.refs, c.refs, sizeof body.refs);
      body.message = kLockStateChanged;
      return !ipc::io_interest_notify(c.notifier, kOSNotificationMessageID, &body, sizeof body);
    });
  }
}

}  // namespace

void init(const char* root) {
  const std::string home = aks::key_store::parent_dir_of(root);
  g_shared = new (shm::alloc(sizeof(Shared))) Shared();
  if (home.empty() || home == "/") return;
  g_file = home + "/passcode.key";
  g_state_file = home + "/passcode.state";
  if (access((home + "/passcode.on").c_str(), F_OK) != 0) {
    unlink(g_state_file.c_str());
    return;
  }
  g_shared->allowed = true;
  tell_app_locked();
  const int fd = open(g_file.c_str(), O_RDONLY | O_CLOEXEC);
  if (fd < 0) return;
  Record r;
  const bool whole = read(fd, &r, sizeof r) == static_cast<ssize_t>(sizeof r) && valid(r);
  close(fd);
  if (!whole) {
    // Neither open nor locked for good on a guess: it cannot be checked, so it is no passcode.
    logf("ikernel: passcode.key is damaged: iOS starts without a passcode");
    return;
  }
  g_shared->record = r;
  g_shared->set = g_shared->locked = true;
  tell_app_locked();
  logf("ikernel: iOS has a passcode: it starts locked");
}

bool allowed() { return g_shared && g_shared->allowed; }

bool is_set() {
  if (!g_shared) return false;
  shm::Hold hold(g_shared->lock);
  return g_shared->set;
}

bool locked() {
  if (!g_shared) return false;
  shm::Hold hold(g_shared->lock);
  return g_shared->set && g_shared->locked;
}

void state(uint32_t* flags, std::vector<uint8_t>* der) {
  bool set = false, is_locked = false;
  uint32_t wait = 0, failed = 0;
  if (g_shared) {
    shm::Hold hold(g_shared->lock);
    set = g_shared->set;
    is_locked = g_shared->locked;
    wait = backoff(g_shared->record, now());
    failed = g_shared->record.failed;
  }
  if (flags) *flags = lock_flags(set, is_locked);
  if (der) *der = device_state(set, is_locked, wait, failed);
}

void lock() {
  if (!g_shared) return;
  {
    shm::Hold hold(g_shared->lock);
    if (!g_shared->set || g_shared->locked) return;
    g_shared->locked = true;
    changed_locked();
  }
  shm::futex_wake_all(&g_shared->generation);
}

Result check(const uint8_t* code, size_t length, bool unlock) {
  if (!g_shared || length > kMaxLength) return Result::kError;
  Record r;
  {
    shm::Hold hold(g_shared->lock);
    if (!g_shared->set) return length ? Result::kWrong : Result::kOk;
    if (!length) return Result::kWrong;  // no attempt: some callers ask with nothing first
    if (backoff(g_shared->record, now())) return Result::kWait;
    count_attempt(g_shared->record, now());
    if (!save(g_shared->record)) {
      logf("iokit: passcode.key cannot be written (errno %d)", errno);
      return Result::kError;
    }
    r = g_shared->record;
  }
  const bool ok = matches(r, code, length);  // slow by design: without the lock
  {
    shm::Hold hold(g_shared->lock);
    // Another process may have changed the passcode meanwhile: then this check is of the old one.
    if (!g_shared->set || memcmp(g_shared->record.hash, r.hash, sizeof r.hash)) return Result::kWrong;
    if (ok) {
      g_shared->record.failed = 0;
      g_shared->record.blocked_until = 0;
      save(g_shared->record);
      if (unlock) g_shared->locked = false;
    }
    if (!ok || unlock) changed_locked();
  }
  shm::futex_wake_all(&g_shared->generation);
  logf("iokit: a passcode was %s%s", ok ? "right" : "wrong", ok && unlock ? ": iOS is unlocked" : "");
  return ok ? Result::kOk : Result::kWrong;
}

Result change(const uint8_t* old_code, size_t old_length, const uint8_t* code, size_t length) {
  if (!g_shared || length > kMaxLength) return Result::kError;
  if (!g_shared->allowed) return length ? Result::kWrong : Result::kOk;
  if (is_set()) {
    const Result r = check(old_code, old_length, false);
    if (r != Result::kOk) return r;
  }
  if (!length) {
    {
      shm::Hold hold(g_shared->lock);
      if (unlink(g_file.c_str()) != 0 && errno != ENOENT) return Result::kError;
      g_shared->set = g_shared->locked = false;
      g_shared->record = {};
      changed_locked();
    }
    shm::futex_wake_all(&g_shared->generation);
    logf("iokit: iOS has no passcode");
    return Result::kOk;
  }
  uint8_t salt[16];
  if (!aks::default_random(salt, sizeof salt)) return Result::kError;
  const Record r = make(code, length, salt);
  {
    shm::Hold hold(g_shared->lock);
    if (!save(r)) return Result::kError;
    g_shared->record = r;
    g_shared->set = true;
    g_shared->locked = false;
    changed_locked();
  }
  shm::futex_wake_all(&g_shared->generation);
  logf("iokit: iOS has a new passcode");
  return Result::kOk;
}

uint64_t add_interest(uint32_t port, const uint64_t refs[8], uint64_t service_node) {
  if (!g_shared) return 0;
  std::lock_guard<std::mutex> hold(g_clients_lock);
  Client c{};
  c.generation = g_shared->generation.load(std::memory_order_acquire);
  c.notifier = ipc::io_interest_create(port, service_node);
  if (!c.notifier) return 0;
  if (!g_watching) {
    pthread_t thread;
    void* baseline = reinterpret_cast<void*>(static_cast<uintptr_t>(c.generation));
    if (int err = create_host_thread(&thread, nullptr, watch_main, baseline)) {
      logf("ikernel: no thread for the lock state (errno %d)", err);
      ipc::io_interest_cancel(c.notifier);
      return 0;
    }
    pthread_detach(thread);
    g_watching = true;
  }
  memcpy(c.refs, refs, sizeof c.refs);
  g_clients.push_back(c);
  return c.notifier;
}

void before_fork() { g_clients_lock.lock(); }

void after_fork(bool child) {
  if (child) {
    g_clients.clear();
    g_watching = false;
  }
  g_clients_lock.unlock();
}

}  // namespace idroid::passcode
