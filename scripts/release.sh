#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
keys=${LITEFIN_SIGNING_DIR:-"$HOME/.litefin-signing"}
tools="${ANDROID_HOME:?Set ANDROID_HOME}/build-tools/36.0.0"
for file in legacy.jks release.p12 password lineage; do
    test -r "$keys/$file" || { echo "Missing signing input: $file" >&2; exit 1; }
done
./gradlew testDebugUnitTest assembleDebug assembleOptimized -Parm64Only
apk=app/build/outputs/apk/optimized/app-optimized-unsigned.apk
version=$("$tools/aapt" dump badging "$apk" | sed -n "s/^package: name='dev.litefin' .*versionName='\([^']*\)'.*/\1/p")
test -n "$version"
mkdir -p build
name="LiteFin-v$version-arm64.apk"
tmp=$(mktemp -d build/sign.XXXXXXXX)
trap 'rm -f "$tmp/$name"; rmdir "$tmp"' EXIT
"$tools/apksigner" sign --out "$tmp/$name" --v4-signing-enabled false \
    --ks "$keys/legacy.jks" --ks-pass pass:android --next-signer \
    --ks "$keys/release.p12" --ks-pass "file:$keys/password" \
    --lineage "$keys/lineage" --rotation-min-sdk-version 28 "$apk"
for sdk in 26 27 28 32 33 35; do
    expected=704eb631dbca61f83c7d71a797d020b3cd957048a7384df78863e4ec48e404af
    if [ "$sdk" -ge 28 ]; then expected=a6aa5a0b7aaa4fd42f380d082735bb481cf80733feb0b2ba925de37e5348aed9; fi
    info=$("$tools/apksigner" verify --min-sdk-version "$sdk" --max-sdk-version "$sdk" --print-certs "$tmp/$name")
    echo "$info" | grep -F "Signer #1 certificate SHA-256 digest: $expected"
done
"$tools/apksigner" verify "$tmp/$name"
mv "$tmp/$name" "build/$name"
(cd build && shasum -a 256 "$name" > "$name.sha256")
