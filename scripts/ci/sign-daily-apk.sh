#!/usr/bin/env bash
# Re-sign the tested optimized payload; never distribute the runner debug identity.
set +x  # The workflow or caller may have enabled xtrace; never expand a password in traces.
set -euo pipefail
umask 077
export -n JFM_DAILY_STORE_PASSWORD JFM_DAILY_KEY_PASSWORD
: "${JFM_DAILY_STORE_FILE:?Missing daily keystore}"
: "${JFM_DAILY_STORE_PASSWORD:?Missing daily store password}"
: "${JFM_DAILY_KEY_ALIAS:?Missing daily alias}"
: "${JFM_DAILY_KEY_PASSWORD:?Missing daily key password}"
[[ $# -eq 2 ]] || { echo 'Usage: sign-daily-apk.sh INPUT.apk OUTPUT.apk' >&2; exit 64; }
input=$1
output=$2
[[ -f "$input" && -s "$input" && -f "$JFM_DAILY_STORE_FILE" && "$output" == *.apk ]] || exit 1
out_dir=$(dirname -- "$output")
name=$(basename -- "$output")
repo=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
for target in "$output" "$out_dir/SHA256SUMS" "$out_dir/daily-certificate.txt"; do
  [[ ! -L "$target" && ( ! -e "$target" || -f "$target" ) ]] || exit 1
  [[ ! "$input" -ef "$target" && ! "$JFM_DAILY_STORE_FILE" -ef "$target" ]] || exit 1
done
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
APKSIGNER=${APKSIGNER:-$sdk/build-tools/36.0.0/apksigner}
ZIPALIGN=${ZIPALIGN:-$sdk/build-tools/36.0.0/zipalign}
AAPT2=${AAPT2:-$sdk/build-tools/36.0.0/aapt2}
mkdir -p -- "$out_dir"
tmp=$(mktemp -d -- "$out_dir/.daily-sign.XXXXXX")
trap 'rm -rf -- "$tmp"' EXIT
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM
"$AAPT2" dump badging "$input" > "$tmp/badging.txt"
grep -Eq "^package: name='dev.junta.firmamobile' " "$tmp/badging.txt"
"$AAPT2" dump xmltree --file AndroidManifest.xml "$input" > "$tmp/manifest.txt"
if grep -Eq 'android:debuggable.*=true|android:testOnly.*=true|ProtocolProbeActivity|E2eControl' "$tmp/manifest.txt"; then
  echo 'Daily APK must not contain debug/test flags or control components' >&2; exit 1
fi
grep -Eq 'android:allowBackup.*=false' "$tmp/manifest.txt"
grep -Eq 'android:usesCleartextTraffic.*=false' "$tmp/manifest.txt"
"$ZIPALIGN" -c -p 4 "$input"
JFM_DAILY_STORE_PASSWORD=$JFM_DAILY_STORE_PASSWORD JFM_DAILY_KEY_PASSWORD=$JFM_DAILY_KEY_PASSWORD \
"$APKSIGNER" sign --ks "$JFM_DAILY_STORE_FILE" \
  --ks-pass env:JFM_DAILY_STORE_PASSWORD --key-pass env:JFM_DAILY_KEY_PASSWORD \
  --ks-key-alias "$JFM_DAILY_KEY_ALIAS" --v1-signing-enabled true \
  --v2-signing-enabled true --v3-signing-enabled true --v4-signing-enabled false \
  --out "$tmp/daily.apk" "$input"
"$APKSIGNER" verify --verbose --print-certs "$tmp/daily.apk" > "$tmp/certificate.txt"
python3 "$repo/tools/verify_daily_apk_signature.py" --report "$tmp/certificate.txt" \
  --expected "$repo/config/signing/daily-cert-sha256.txt"
"$ZIPALIGN" -c -p 4 "$tmp/daily.apk"
python3 "$repo/tools/verify_legal_bundle.py" --apk "$tmp/daily.apk"
# Prepare all outputs before publishing the verified APK. Hash the final basename.
mkdir -- "$tmp/publish"
mv -- "$tmp/daily.apk" "$tmp/publish/$name"
(cd -- "$tmp/publish" && sha256sum -- "$name") > "$tmp/SHA256SUMS"
mv -f -- "$tmp/certificate.txt" "$out_dir/daily-certificate.txt"
mv -f -- "$tmp/SHA256SUMS" "$out_dir/SHA256SUMS"
mv -f -- "$tmp/publish/$name" "$output"
