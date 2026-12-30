// SPDX-License-Identifier: GPL-3.0-or-later

// The part of reims-vgpu's C API gpu-host uses, for a device that is not in this process: the
// PCI function (1234:5247) QEMU gives an emulated machine (tools/pc), with the library, the
// Vulkan driver and the GPU on the other side of it, in QEMU. Linked in place of the library.
//
// The registers are BAR 0 and the region BAR 2, both mapped from sysfs: the region's file is what
// gpu-host hands to ikernel (Host::find_region_file).
// The interrupt is the function's one MSI-X vector, through vfio-pci without an IOMMU: the
// machine has none, and the device reaches no memory of the guest's but what it is given.
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/vfio.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/eventfd.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <unistd.h>

#include <string>
#include <thread>

#include "reims_vgpu.h"

struct RvgGraphicsDevice {
  volatile uint32_t* registers = nullptr;
  void* region = nullptr;
  uint64_t region_size = 0;
  int region_fd = -1, container = -1, group = -1, device = -1, irq = -1;
  RvgGraphicsRaiseFn raise = nullptr;
  void* ctx = nullptr;
};

namespace {

constexpr char kDevices[] = "/sys/bus/pci/devices/";

bool write_file(const std::string& path, const std::string& text) {
  const int fd = open(path.c_str(), O_WRONLY | O_CLOEXEC);
  if (fd < 0) return false;
  const bool ok = write(fd, text.data(), text.size()) == static_cast<ssize_t>(text.size());
  close(fd);
  return ok;
}

unsigned read_hex(const std::string& path) {
  unsigned v = 0;
  if (FILE* f = fopen(path.c_str(), "re")) {
    if (fscanf(f, "%x", &v) != 1) v = 0;
    fclose(f);
  }
  return v;
}

std::string find_function() {
  std::string found;
  if (DIR* dir = opendir(kDevices)) {
    while (dirent* e = readdir(dir)) {
      const std::string at = std::string(kDevices) + e->d_name;
      if (e->d_name[0] != '.' && read_hex(at + "/vendor") == RVG_GRAPHICS_PCI_VENDOR_ID &&
          read_hex(at + "/device") == RVG_GRAPHICS_PCI_DEVICE_ID) {
        found = e->d_name;
        break;
      }
    }
    closedir(dir);
  }
  return found;
}

bool fail(const char* what) {
  fprintf(stderr, "gpu-host: the PCI device: %s: %s\n", what, strerror(errno));
  return false;
}

// Gives the function to vfio-pci and opens it: the first open enables its memory.
bool open_vfio(RvgGraphicsDevice* d, const std::string& name) {
  const std::string at = kDevices + name;
  write_file("/sys/module/vfio/parameters/enable_unsafe_noiommu_mode", "1");
  char link[256] = {};
  if (readlink((at + "/driver").c_str(), link, sizeof link - 1) < 0 || !strstr(link, "vfio-pci")) {
    write_file(at + "/driver/unbind", name);
    if (!write_file(at + "/driver_override", "vfio-pci")) return fail("driver_override");
    if (!write_file("/sys/bus/pci/drivers_probe", name)) return fail("drivers_probe");
  }
  memset(link, 0, sizeof link);
  if (readlink((at + "/iommu_group").c_str(), link, sizeof link - 1) < 0) return fail("iommu_group");
  const char* number = strrchr(link, '/');
  if (!number) return fail("iommu_group's name");
  const std::string group = std::string("/dev/vfio/noiommu-") + (number + 1);
  if ((d->container = open("/dev/vfio/vfio", O_RDWR | O_CLOEXEC)) < 0) return fail("/dev/vfio/vfio");
  if ((d->group = open(group.c_str(), O_RDWR | O_CLOEXEC)) < 0) return fail(group.c_str());
  if (ioctl(d->group, VFIO_GROUP_SET_CONTAINER, &d->container) != 0) return fail("SET_CONTAINER");
  if (ioctl(d->container, VFIO_SET_IOMMU, VFIO_NOIOMMU_IOMMU) != 0) return fail("SET_IOMMU");
  if ((d->device = ioctl(d->group, VFIO_GROUP_GET_DEVICE_FD, name.c_str())) < 0) return fail("GET_DEVICE_FD");
  return true;
}

bool map_bars(RvgGraphicsDevice* d, const std::string& name) {
  const std::string at = kDevices + name;
  unsigned long long ends[6][2] = {};
  if (FILE* f = fopen((at + "/resource").c_str(), "re")) {
    for (auto& r : ends)
      if (fscanf(f, "%llx %llx %*x", &r[0], &r[1]) != 2) break;
    fclose(f);
  }
  const auto& r = ends[RVG_GRAPHICS_PCI_BAR_REGION];
  if (!r[0] || r[1] <= r[0]) return errno = ENODEV, fail("no region");
  d->region_size = r[1] - r[0] + 1;
  const int regs = open((at + "/resource0").c_str(), O_RDWR | O_CLOEXEC);
  if (regs < 0) return fail("resource0");
  void* m = mmap(nullptr, RVG_GRAPHICS_REGISTERS_SIZE, PROT_READ | PROT_WRITE, MAP_SHARED, regs, 0);
  close(regs);
  if (m == MAP_FAILED) return fail("the registers");
  d->registers = static_cast<volatile uint32_t*>(m);
  // Write-combined is Normal memory: unaligned and zeroing stores work in it, as they do in the
  // memfd the library maps where it is in the process.
  if ((d->region_fd = open((at + "/resource2_wc").c_str(), O_RDWR | O_CLOEXEC)) < 0) return fail("resource2_wc");
  m = mmap(nullptr, d->region_size, PROT_READ | PROT_WRITE, MAP_SHARED, d->region_fd, 0);
  if (m == MAP_FAILED) return fail("the region");
  d->region = m;
  return true;
}

// The interrupt is a write of the function's to memory, which it may make as a bus master only.
bool master_bus(const std::string& name) {
  const int fd = open((kDevices + name + "/config").c_str(), O_RDWR | O_CLOEXEC);
  if (fd < 0) return fail("config");
  constexpr off_t kCommand = 4;
  uint16_t command = 0;
  bool ok = pread(fd, &command, sizeof command, kCommand) == sizeof command;
  command |= 4;
  ok = ok && pwrite(fd, &command, sizeof command, kCommand) == sizeof command;
  close(fd);
  return ok || fail("bus mastering");
}

bool take_interrupts(RvgGraphicsDevice* d) {
  if ((d->irq = eventfd(0, EFD_CLOEXEC)) < 0) return fail("eventfd");
  alignas(vfio_irq_set) char bytes[sizeof(vfio_irq_set) + sizeof(int)] = {};
  auto* set = reinterpret_cast<vfio_irq_set*>(bytes);
  set->argsz = sizeof bytes;
  set->flags = VFIO_IRQ_SET_DATA_EVENTFD | VFIO_IRQ_SET_ACTION_TRIGGER;
  set->index = VFIO_PCI_MSIX_IRQ_INDEX;
  set->start = 0;
  set->count = 1;
  memcpy(set->data, &d->irq, sizeof(int));
  if (ioctl(d->device, VFIO_DEVICE_SET_IRQS, set) != 0) return fail("MSI-X");
  std::thread([d] {
    pthread_setname_np(pthread_self(), "gpu-interrupt");
    for (uint64_t n;;) {
      if (read(d->irq, &n, sizeof n) == sizeof n) d->raise(d->ctx, 0);
      else if (errno != EINTR) return;
    }
  }).detach();
  return true;
}

}  // namespace

extern "C" {

int idroid_pci_region_file(const RvgGraphicsDevice* device);

RvgStatus rvg_graphics_device_create(const RvgGraphicsDeviceConfig* config, RvgGraphicsDevice** device) {
  const std::string name = find_function();
  if (name.empty()) {
    fprintf(stderr, "gpu-host: this machine has no reims-graphics device\n");
    return RVG_ERR_HOST_RESOURCES;
  }
  // Kept until the process ends, as gpu-host keeps the library's.
  auto* d = new RvgGraphicsDevice;
  d->raise = config->callbacks->raise_interrupt;
  d->ctx = config->callbacks->ctx;
  if (!open_vfio(d, name) || !map_bars(d, name) || !master_bus(name) || !take_interrupts(d))
    return RVG_ERR_HOST_RESOURCES;
  *device = d;
  return RVG_OK;
}

uint32_t rvg_graphics_device_mmio_read(RvgGraphicsDevice* device, uint64_t offset) {
  return offset < RVG_GRAPHICS_REGISTERS_SIZE ? device->registers[offset / 4] : 0;
}

void rvg_graphics_device_mmio_write_taking(RvgGraphicsDevice* device, uint64_t offset, uint32_t value) {
  // What the caller put in the rings has to be there before the device is told of it.
  __atomic_thread_fence(__ATOMIC_SEQ_CST);
  asm volatile("dsb sy" ::: "memory");
  if (offset < RVG_GRAPHICS_REGISTERS_SIZE) device->registers[offset / 4] = value;
}

void* rvg_graphics_device_region(const RvgGraphicsDevice* device, uint64_t* size) {
  if (size) *size = device->region_size;
  return device->region;
}

int idroid_pci_region_file(const RvgGraphicsDevice* device) { return fcntl(device->region_fd, F_DUPFD_CLOEXEC, 3); }

// The machine offers no Shared pool to this side: shared buffers are the region's.
uint64_t rvg_graphics_device_pool_range(const RvgGraphicsDevice*, uint64_t* length) {
  if (length) *length = 0;
  return 0;
}
RvgStatus rvg_graphics_device_pool_added(RvgGraphicsDevice*, uint64_t) { return RVG_ERR_INVALID_ARGUMENT; }
RvgStatus rvg_graphics_device_pool_removed(RvgGraphicsDevice*, uint64_t) { return RVG_ERR_INVALID_ARGUMENT; }

// Only the library in the process answers this at once: refused, gpu-host asks it by the ring.
RvgStatus rvg_graphics_device_heap_texture_size(const RvgGraphicsDevice*, const uint8_t*, size_t, uint8_t*,
                                                size_t) {
  return RVG_ERR_INVALID_ARGUMENT;
}

// The device outlives this process, in QEMU: nothing to wait for here.
bool rvg_quiesce_for_exit(uint64_t) { return true; }

}  // extern "C"
