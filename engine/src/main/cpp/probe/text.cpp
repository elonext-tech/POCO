#include "probe/text.h"

namespace poco {
namespace {
void put(Text& t, char c) {
  if (t.size + 1 < Text::kCapacity) {
    t.data[t.size++] = c;
    t.data[t.size] = '\0';
  }
}
}  // namespace

void Text::append(const char* s) {
  for (; s && *s; ++s) put(*this, *s);
}
void Text::appendClean(const char* s) {
  for (; s && *s; ++s) put(*this, *s >= 0x20 && *s < 0x7F && *s != '|' ? *s : '?');
}
void Text::appendUnsigned(uint64_t v) {
  char tmp[21];
  int n = 0;
  do { tmp[n++] = static_cast<char>('0' + v % 10); v /= 10; } while (v);
  while (n) put(*this, tmp[--n]);
}
void Text::appendSigned(int64_t v) {
  if (v < 0) put(*this, '-');
  appendUnsigned(v < 0 ? uint64_t{0} - static_cast<uint64_t>(v) : static_cast<uint64_t>(v));
}
void Text::kv(const char* key, const char* value) {
  append(key); append("="); appendClean(value); append("\n");
}
void Text::kv(const char* key, uint64_t value) {
  append(key); append("="); appendUnsigned(value); append("\n");
}

size_t utf8ToUtf16(const char* in, size_t inSize, uint16_t* out, size_t outCapacity) {
  size_t i = 0, o = 0;
  while (i < inSize && o < outCapacity) {
    const uint8_t c = static_cast<uint8_t>(in[i]);
    if (c < 0x80) { out[o++] = c; ++i; continue; }
    const int extra = c >= 0xF0 && c < 0xF5 ? 3 : c >= 0xE0 && c < 0xF0 ? 2 : c >= 0xC2 && c < 0xE0 ? 1 : 0;
    uint32_t cp = extra == 3 ? c & 0x07 : extra == 2 ? c & 0x0F : c & 0x1F;
    bool ok = extra > 0 && inSize - i > static_cast<size_t>(extra);
    for (int k = 1; ok && k <= extra; ++k) {
      const uint8_t d = static_cast<uint8_t>(in[i + k]);
      ok = (d & 0xC0) == 0x80;
      cp = cp << 6 | (d & 0x3F);
    }
    // Formas longas, substitutos e fora do intervalo são inválidos.
    ok = ok && !(extra == 2 && (cp < 0x800 || (cp >= 0xD800 && cp < 0xE000))) &&
         !(extra == 3 && (cp < 0x10000 || cp > 0x10FFFF));
    if (!ok) { out[o++] = 0xFFFD; ++i; continue; }
    if (cp >= 0x10000) {
      if (outCapacity - o < 2) break;
      cp -= 0x10000;
      out[o++] = static_cast<uint16_t>(0xD800 | cp >> 10);
      out[o++] = static_cast<uint16_t>(0xDC00 | (cp & 0x3FF));
    } else {
      out[o++] = static_cast<uint16_t>(cp);
    }
    i += static_cast<size_t>(extra) + 1;
  }
  return o;
}
}  // namespace poco
