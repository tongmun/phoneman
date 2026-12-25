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
# 통문 서버와 앱의 버전은 독립적이다. 기존 시험판(2001)보다 높은 설치 번호를 유지한다.
sed -i -E 's/^( +versionName = ).*/\1"0.0.1"/;s/^( +versionCode = ).*/\12002/' app/build.gradle.kts
grep -Eq '^ +versionName = "0\.0\.1"$' app/build.gradle.kts
grep -Eq '^ +versionCode = 2002$' app/build.gradle.kts
# 용골은 Kotlin 파일만 생성본에 복사하므로 화면과 런처의 공용 리소스도 배치한다.
cp -R "$here/yongol/cli/custom/android/res/." app/src/main/res/
for variant in debug release; do
    mkdir -p "app/src/$variant"
    cp "$here/AndroidManifest.xml" "app/src/$variant/"
done
