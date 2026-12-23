#pragma once
#include <dlfcn.h>
#include <stddef.h>
#include <stdint.h>

namespace poco {

// Bibliotecas do sistema nunca são descarregadas: a NNAPI e os drivers criam threads próprias
// (HwBinder) que continuam executando dentro delas; dlclose derrubaria o processo.
inline void* openSystemLibrary(const char* soname) {
  return dlopen(soname, RTLD_NOW | RTLD_LOCAL | RTLD_NODELETE);
}


// Buffer de texto fixo, truncado em segurança e sempre terminado em NUL.
struct Text {
  static constexpr size_t kCapacity = 4096;
  char data[kCapacity] = {};
  size_t size = 0;

  void append(const char* s);
  void appendClean(const char* s);           // troca não-ASCII/controlo/'|' por '?'
  void appendUnsigned(uint64_t v);
  void appendSigned(int64_t v);
  void kv(const char* key, const char* value);  // "key=valor limpo\n"
  void kv(const char* key, uint64_t value);
};

// UTF-8 -> UTF-16; bytes inválidos viram U+FFFD. Devolve unidades escritas.
size_t utf8ToUtf16(const char* in, size_t inSize, uint16_t* out, size_t outCapacity);

}  // namespace poco
