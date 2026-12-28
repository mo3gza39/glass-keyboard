#!/usr/bin/env bash
set -euo pipefail
mkdir -p work out
gh release download build-2-unsigned --pattern "*.apk" --dir work
ls -la work
unsigned=$(ls work/*.apk | head -1)
echo "$KEYSTORE_BASE64" | base64 -d > "$RUNNER_TEMP/release.jks"
signer=""
for v in 35.0.0 34.0.0 33.0.2; do [ -x "$ANDROID_HOME/build-tools/$v/apksigner" ] && { signer="$ANDROID_HOME/build-tools/$v/apksigner"; break; }; done
[ -n "$signer" ] || signer=$(ls "$ANDROID_HOME"/build-tools/*/apksigner | sort -V | head -1)
zipalign_bin=$(dirname "$signer")/zipalign
"$zipalign_bin" -f -p 4 "$unsigned" work/aligned.apk
"$signer" sign --ks "$RUNNER_TEMP/release.jks" --ks-pass "pass:$KEYSTORE_PASSWORD" --ks-key-alias "$KEY_ALIAS" --key-pass "pass:$KEY_PASSWORD" --out out/Glass-Keyboard-Build-2-signed-test.apk work/aligned.apk
rm -f "$RUNNER_TEMP/release.jks"
"$signer" verify --print-certs out/Glass-Keyboard-Build-2-signed-test.apk | tee out/certs.txt
sha256sum out/Glass-Keyboard-Build-2-signed-test.apk | tee out/sha256.txt
gh release delete build-2-signed-test --yes --cleanup-tag || true
gh release create build-2-signed-test out/Glass-Keyboard-Build-2-signed-test.apk --prerelease --title "Build 2 signed test" --notes "Build 2 signed with the release key from branch sign/build2 for owner testing. Pre-release, not Latest."
