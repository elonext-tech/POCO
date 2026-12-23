#!/usr/bin/env bash
# Compila o AAR duas vezes, em pastas diferentes e sem cache, a partir do commit atual, e compara os artefatos.
set -euo pipefail
cd "$(dirname "$0")/.."
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
commit=$(git rev-parse HEAD)
build() {
  git clone -q . "$work/$1"
  (cd "$work/$1" && ./gradlew :engine:assembleRelease :core:jar --no-build-cache --console=plain -q > "$work/$1.log" 2>&1) || { tail -20 "$work/$1.log"; return 1; }
}
build primeira; build segunda-pasta
{
  echo "commit $commit"
  for a in engine/build/outputs/aar/engine-release.aar core/build/libs/core-0.1.0.jar; do
    x=$(sha256sum < "$work/primeira/$a" | cut -c1-64); y=$(sha256sum < "$work/segunda-pasta/$a" | cut -c1-64)
    [[ $x == "$y" ]] && r=IGUAL || r=DIFERENTE
    echo "$r $a $x $y"
  done
} | tee reports/reproducible.txt
! grep -q DIFERENTE reports/reproducible.txt
