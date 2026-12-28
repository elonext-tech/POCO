#!/usr/bin/env bash
# Atualiza os arquivos de trava depois de uma mudança intencional de dependência.
set -euo pipefail
cd "$(dirname "$0")/.."
./gradlew :core:dependencies :engine:dependencies :sample:dependencies :benchmark:dependencies :macrobenchmark:dependencies :thermal-core:dependencies :thermal:dependencies :memory-core:dependencies :memory:dependencies :battery-core:dependencies :battery:dependencies :voice-core:dependencies :voice-onnx:dependencies :voice:dependencies :app:dependencies $(for m in intelligence-core voice-sherpa onnx-bridge security sync-engine android-sdk neural-core; do echo ":assistant:$m:dependencies"; done) --write-locks --no-configuration-cache -q > /dev/null
