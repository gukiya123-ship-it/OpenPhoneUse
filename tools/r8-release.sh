#!/usr/bin/env bash
# Builds the R8 release APK (shrunk, optimized, obfuscated: no -PnoMinify), checks that it carries this fork's fixed
# signing key, and leaves it in dist/ with its checksum. Run from the repository root; the R8 release workflow calls it
# on a runner with the memory R8 needs, and the same commands work on any machine that has it.
set -euo pipefail

cd "$(dirname "$0")/.."

# The SHA-256 of the fork's signing certificate ("OpenPhoneUse fixed signing"); a build signed by anything else would
# not install over the app already on the phone.
EXPECTED_CERT=f50793fa75dfa29fab03a08e91c88fe510fe21ddc177fce52b4216ac1caeb73c

./gradlew assembleRelease -x lintVitalRelease --console=plain

apk="app/build/outputs/apk/release/app-release.apk"
test -f "$apk"
tools="$(ls -d "${ANDROID_HOME:-/opt/android-sdk}"/build-tools/* | sort -V | tail -n 1)"
"$tools/apksigner" verify --print-certs "$apk" | tee certs.txt
grep -qi "certificate SHA-256 digest: $EXPECTED_CERT" certs.txt \
  || { echo "::error::The APK is not signed with the fork's fixed key ($EXPECTED_CERT); it would not install as an update."; exit 1; }

version="$(sed -n 's/^ *versionName = "\(.*\)"/\1/p' app/build.gradle.kts)"
code="$(sed -n 's/^ *versionCode = \(.*\)/\1/p' app/build.gradle.kts)"
test -n "$version"
mkdir -p dist
out="dist/PhoneUse-v${version}-public.apk"
cp "$apk" "$out"
(cd dist && sha256sum "$(basename "$out")" > SHA256SUMS.txt && cat SHA256SUMS.txt)

{
  echo "OpenPhoneUse $version (versionCode $code), built with R8, signed with the fork's fixed key."
  echo
  echo "| dex | bytes |"
  echo "|---|---|"
  unzip -l "$out" | awk '$4 ~ /^classes.*\.dex$/ { printf "| %s | %s |\n", $4, $1 }'
  echo
  echo "APK bytes: $(stat -c %s "$out")"
  echo
  cat certs.txt
} | tee -a "${GITHUB_STEP_SUMMARY:-/dev/null}"

rm -f certs.txt
