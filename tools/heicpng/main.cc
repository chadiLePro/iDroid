// SPDX-License-Identifier: GPL-3.0-or-later
//
// iOS 16's software HEVC decoder does not give the alpha of a HEIC (a monochrome picture next
// to the colour one), so the system's layered wallpapers lose every layer that has alpha.
// This writes those pictures of an installed root as PNG under the same names: ImageIO goes by
// a file's contents, not its name.
//
//   heicpng <dir> <class> <backup dir>
//
// Every *.HEIC below <dir> with <class> in its path and with alpha is replaced, once; the
// original goes to <backup dir>. Prints how many it wrote. Exit 0 if none failed.
#include <dirent.h>
#include <fcntl.h>
#include <libheif/heif.h>
#include <sys/stat.h>
#include <unistd.h>
#include <zlib.h>

#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

namespace {
using Bytes = std::vector<uint8_t>;
int wrote, failed;

bool save(const std::string& path, const uint8_t* p, size_t n) {
  int fd = open(path.c_str(), O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC | O_NOFOLLOW, 0644);
  if (fd < 0) return false;
  bool ok = true;
  while (ok && n) {
    ssize_t k = write(fd, p, n);
    if (k <= 0) ok = false;
    else p += k, n -= static_cast<size_t>(k);
  }
  ok = ok && fsync(fd) == 0;
  return close(fd) == 0 && ok;
}

void u32(Bytes& b, uint32_t v) {
  for (int s = 24; s >= 0; s -= 8) b.push_back(static_cast<uint8_t>(v >> s));
}

void chunk(Bytes& out, const char* type, const Bytes& data) {
  u32(out, static_cast<uint32_t>(data.size()));
  size_t at = out.size();
  out.insert(out.end(), type, type + 4);
  out.insert(out.end(), data.begin(), data.end());
  u32(out, static_cast<uint32_t>(crc32(0, &out[at], static_cast<uInt>(out.size() - at))));
}

bool deflated(const Bytes& in, Bytes& out) {
  uLongf n = compressBound(in.size());
  out.resize(n);
  if (compress2(out.data(), &n, in.data(), in.size(), 6) != Z_OK) return false;
  out.resize(n);
  return true;
}

bool png(const uint8_t* px, int stride, int w, int h, const Bytes& icc, Bytes& out) {
  static const uint8_t magic[] = {0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};
  out.assign(magic, magic + 8);
  Bytes d;
  u32(d, static_cast<uint32_t>(w));
  u32(d, static_cast<uint32_t>(h));
  d.insert(d.end(), {8, 6, 0, 0, 0});  // 8 bits, RGBA
  chunk(out, "IHDR", d);
  Bytes z;
  if (!icc.empty()) {
    if (!deflated(icc, z)) return false;
    d = {'i', 'c', 'c', 0, 0};
    d.insert(d.end(), z.begin(), z.end());
    chunk(out, "iCCP", d);
  } else {
    chunk(out, "sRGB", {0});
  }
  size_t row = static_cast<size_t>(w) * 4;
  Bytes raw;
  raw.reserve((row + 1) * static_cast<size_t>(h));
  for (int y = 0; y < h; ++y) {
    const uint8_t* s = px + static_cast<ptrdiff_t>(y) * stride;
    const uint8_t* up = y ? s - stride : nullptr;
    raw.push_back(y ? 2 : 0);  // "up" filter
    for (size_t i = 0; i < row; ++i) raw.push_back(static_cast<uint8_t>(s[i] - (up ? up[i] : 0)));
  }
  if (!deflated(raw, z)) return false;
  chunk(out, "IDAT", z);
  chunk(out, "IEND", {});
  return true;
}

// 1: written, 0: nothing to do, -1: failed.
int convert(const std::string& path, const std::string& backup) {
  FILE* f = fopen(path.c_str(), "rbe");
  if (!f) return -1;
  Bytes in;
  uint8_t buf[65536];
  for (size_t n; (n = fread(buf, 1, sizeof buf, f)) > 0 && in.size() < (64u << 20);) in.insert(in.end(), buf, buf + n);
  fclose(f);
  if (in.size() < 12 || memcmp(&in[4], "ftyp", 4) != 0) return 0;  // done before

  heif_context* ctx = heif_context_alloc();
  heif_image_handle* handle = nullptr;
  heif_image* img = nullptr;
  int result = -1;
  heif_error e = heif_context_read_from_memory_without_copy(ctx, in.data(), in.size(), nullptr);
  if (e.code == heif_error_Ok) e = heif_context_get_primary_image_handle(ctx, &handle);
  if (e.code == heif_error_Ok && !heif_image_handle_has_alpha_channel(handle)) {
    result = 0;
  } else if (e.code == heif_error_Ok) {
    e = heif_decode_image(handle, &img, heif_colorspace_RGB, heif_chroma_interleaved_RGBA, nullptr);
    if (e.code == heif_error_Ok) {
      int stride = 0;
      const uint8_t* px = heif_image_get_plane_readonly(img, heif_channel_interleaved, &stride);
      int w = heif_image_get_width(img, heif_channel_interleaved);
      int h = heif_image_get_height(img, heif_channel_interleaved);
      Bytes icc(heif_image_handle_get_raw_color_profile_size(handle)), out;
      if (!icc.empty() && heif_image_handle_get_raw_color_profile(handle, icc.data()).code != heif_error_Ok) icc.clear();
      std::string name = path;
      for (char& c : name)
        if (c == '/') c = '_';
      if (name.size() > 200) name = name.substr(name.size() - 200);
      std::string tmp = path + ".idroid";
      // The original is safe before the new file takes its name.
      if (px && w > 0 && h > 0 && png(px, stride, w, h, icc, out) &&
          save(backup + "/" + name, in.data(), in.size()) && save(tmp, out.data(), out.size()) &&
          rename(tmp.c_str(), path.c_str()) == 0) {
        result = 1;
      } else {
        unlink(tmp.c_str());
      }
    }
  }
  if (e.code != heif_error_Ok) fprintf(stderr, "heicpng: %s: %s\n", path.c_str(), e.message);
  else if (result < 0) fprintf(stderr, "heicpng: %s: cannot write\n", path.c_str());
  heif_image_release(img);
  heif_image_handle_release(handle);
  heif_context_free(ctx);
  return result;
}

void walk(const std::string& dir, const char* cls, const std::string& backup) {
  DIR* d = opendir(dir.c_str());
  if (!d) return;
  std::vector<std::string> names;
  while (dirent* e = readdir(d))
    if (e->d_name[0] != '.') names.emplace_back(e->d_name);
  closedir(d);
  for (const std::string& n : names) {
    std::string p = dir + "/" + n;
    struct stat st;
    if (lstat(p.c_str(), &st) != 0) continue;  // never follows a link out of the root
    if (S_ISDIR(st.st_mode)) walk(p, cls, backup);
    else if (S_ISREG(st.st_mode) && n.size() > 5 && !strcasecmp(n.c_str() + n.size() - 5, ".heic") &&
             p.find(cls) != std::string::npos) {
      int r = convert(p, backup);
      if (r > 0) ++wrote;
      if (r < 0) ++failed;
    }
  }
}
}  // namespace

int main(int argc, char** argv) {
  if (argc != 4) {
    fprintf(stderr, "usage: heicpng <dir> <class> <backup dir>\n");
    return 2;
  }
  mkdir(argv[3], 0700);
  heif_init(nullptr);
  walk(argv[1], argv[2], argv[3]);
  heif_deinit();
  printf("%d\n", wrote);
  return failed ? 1 : 0;
}
