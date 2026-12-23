#pragma once
#include "probe/text.h"

namespace poco {

// Linhas "chave=valor". run=false só toca no loader.
void probeVulkan(bool run, Text& out);

// Enumeração NNAPI (API 29+). -1 = indisponível.
int neuralDeviceCount();
bool neuralDevice(int index, Text& out);  // "nome|tipo|versão|featureLevel"
void verifyNeuralDevice(const char* deviceName, Text& out);  // "OK" | "FAIL:motivo"

bool readProperty(const char* name, Text& out);  // false = inexistente ou vazia
bool isLoadable(const char* soname);             // só nomes da lista permitida

}  // namespace poco
