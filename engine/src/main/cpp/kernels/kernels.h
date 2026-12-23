#pragma once
// Só declarações: nada inline aqui, para não vazar instruções opcionais para a base.
#include <stddef.h>
#include <stdint.h>

namespace poco {

// Soma com wrap em 32 bits (igual a Int do Kotlin).
using DotFn = int32_t (*)(const int8_t* a, const int8_t* b, size_t n);

int32_t dotScalar(const int8_t* a, const int8_t* b, size_t n);
int32_t dotNeon(const int8_t* a, const int8_t* b, size_t n);
int32_t dotDotprod(const int8_t* a, const int8_t* b, size_t n);
int32_t dotI8mm(const int8_t* a, const int8_t* b, size_t n);

// true = resultado correto. Só chamar com a extensão confirmada.
using CheckFn = bool (*)();
bool checkFp16();
bool checkBf16();
bool checkCrc32();
bool checkAes();
bool checkPmull();
bool checkSha2();
bool checkAtomics();

}  // namespace poco

// Impede o compilador de pré-calcular a rotina em vez de emitir a instrução.
#define POCO_LAUNDER(ptr) __asm__ volatile("" : : "r"(ptr) : "memory")
