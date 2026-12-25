#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
here=$(pwd)
out=$(realpath -m "${1:?provide a new build directory}")
mkdir "$out"
cp -R "${TONGMUN:-../tongmun}/yongol" "$out/"
cp -R yongol/cli/custom/android "$out/yongol/cli/custom/"
printf '\n' >> "$out/yongol/manifest.yaml"
cat yongol/mobile.yaml >> "$out/yongol/manifest.yaml"
cd "$out"
"${YONGL:-yongl}" check yongol
"${YONGL:-yongl}" gen yongol artifacts
cd artifacts/android/cli
for variant in debug release; do
    mkdir -p "app/src/$variant"
    cp "$here/AndroidManifest.xml" "app/src/$variant/"
done
