#!/usr/bin/env bash
set -euo pipefail

VARIANT="all"
while [[ $# -gt 0 ]]; do
  case "$1" in
    --variant)
      [[ $# -ge 2 ]] || { echo "Missing value for --variant" >&2; exit 1; }
      VARIANT="$2"
      shift 2
      ;;
    *)
      echo "Unknown argument: $1" >&2
      exit 1
      ;;
  esac
done

case "$VARIANT" in
  all|debug|qa|optimized) ;;
  *)
    echo "Unsupported variant: $VARIANT (expected all|debug|qa|optimized)" >&2
    exit 1
    ;;
esac

find_build_tool() {
  local name=$1
  if command -v "$name" >/dev/null 2>&1; then
    command -v "$name"
    return
  fi
  local sdk_root=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
  [[ -n "$sdk_root" ]] || { echo "Missing Android SDK and $name" >&2; exit 1; }
  local candidate
  candidate=$(find "$sdk_root/build-tools" -mindepth 2 -maxdepth 2 -type f -name "$name" -perm -u+x | sort -V | tail -1)
  [[ -n "$candidate" ]] || { echo "Missing Android build tool: $name" >&2; exit 1; }
  printf '%s\n' "$candidate"
}

APKSIGNER=$(find_build_tool apksigner)
ZIPALIGN=$(find_build_tool zipalign)
AAPT2=$(find_build_tool aapt2)

DEBUG_APK=app/build/outputs/apk/debug/app-debug.apk
QA_APK=app/build/outputs/apk/qa/app-qa.apk
OPTIMIZED_APK=app/build/outputs/apk/optimized/app-optimized.apk
TEST_APK=app/build/outputs/apk/androidTest/qa/app-qa-androidTest.apk

forbidden_canaries=(
  'secret-canary'
  'certificate-signature-secret-canary'
  'qa-secret-token-canary'
  'PASSWORD_CANARY'
  'PKCS12_BYTES_CANARY'
  'raw-document-must-never-be-recorded'
  'ws024-double-tls-canary'
  'cookie-value-must-not-escape'
)

verify_apk_signature() {
  local apk=$1
  [[ -s "$apk" ]] || { echo "Missing APK: $apk" >&2; exit 1; }
  "$ZIPALIGN" -c -p -v 4 "$apk" >/dev/null
  local signature_report
  signature_report=$(mktemp)
  "$APKSIGNER" verify --verbose --print-certs "$apk" >"$signature_report"
  grep -Eq '^Verified using v2 scheme .*: true$' "$signature_report"
  grep -Fxq 'Number of signers: 1' "$signature_report"
  rm -f "$signature_report"
}

verify_no_canaries() {
  local apk=$1
  local strings_file
  strings_file=$(mktemp)
  unzip -p "$apk" | strings >"$strings_file"
  for canary in "${forbidden_canaries[@]}"; do
    if grep -Fq "$canary" "$strings_file"; then
      echo "forbidden canary found in $apk" >&2
      rm -f "$strings_file"
      exit 1
    fi
  done
  rm -f "$strings_file"
}

verify_debug() {
  verify_apk_signature "$DEBUG_APK"
  verify_no_canaries "$DEBUG_APK"
}

verify_qa() {
  verify_apk_signature "$QA_APK"
  verify_apk_signature "$TEST_APK"
  local manifest_report
  manifest_report=$(mktemp)
  "$AAPT2" dump xmltree --file AndroidManifest.xml "$QA_APK" >"$manifest_report"
  grep -Eq 'android:allowBackup.*=false' "$manifest_report"
  grep -Eq 'android:usesCleartextTraffic.*=false' "$manifest_report"
  if grep -Eq 'android:testOnly.*=true' "$manifest_report"; then
    echo "QA APK must not be testOnly" >&2
    rm -f "$manifest_report"
    exit 1
  fi
  rm -f "$manifest_report"
  verify_no_canaries "$QA_APK"
}

verify_optimized() {
  verify_apk_signature "$OPTIMIZED_APK"
  local optimized_badging expected_version optimized_manifest
  optimized_badging=$("$AAPT2" dump badging "$OPTIMIZED_APK")
  expected_version=$(sed -n 's/^versionName=//p' version.properties)
  [[ "$expected_version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "Invalid versionName in version.properties" >&2; exit 1; }
  grep -Fq "versionName='$expected_version'" <<<"$optimized_badging"
  grep -Fq "application-label:'Firma Mobile'" <<<"$optimized_badging"

  optimized_manifest=$(mktemp)
  "$AAPT2" dump xmltree --file AndroidManifest.xml "$OPTIMIZED_APK" >"$optimized_manifest"
  if grep -Eq 'android:debuggable.*=true|android:testOnly.*=true|ProtocolProbeActivity|E2eControl' "$optimized_manifest"; then
    echo "Optimized APK must not contain debug flags or debug control components" >&2
    rm -f "$optimized_manifest"
    exit 1
  fi
  grep -Eq 'android:allowBackup.*=false' "$optimized_manifest"
  grep -Eq 'android:usesCleartextTraffic.*=false' "$optimized_manifest"
  if grep -Fq 'androidx.activity.ComponentActivity' "$optimized_manifest"; then
    echo "Optimized APK must not package the Compose test host Activity" >&2
    rm -f "$optimized_manifest"
    exit 1
  fi
  rm -f "$optimized_manifest"
  verify_no_canaries "$OPTIMIZED_APK"
  python3 tools/verify_legal_bundle.py --apk "$OPTIMIZED_APK"
}

case "$VARIANT" in
  all)
    verify_debug
    verify_qa
    verify_optimized
    ;;
  debug)
    verify_debug
    ;;
  qa)
    verify_qa
    ;;
  optimized)
    verify_optimized
    ;;
esac

echo "Android artifact verification passed ($VARIANT)"
