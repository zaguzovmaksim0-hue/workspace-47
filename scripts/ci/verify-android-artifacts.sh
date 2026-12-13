#!/usr/bin/env bash
set -euo pipefail

# Release is deliberately not a member of --variant all: CI-built candidates
# use a disposable/debug key, not the public distribution identity.
variant=all
signed_release=
case $# in
  0) ;;
  2)
    case "$1" in
      --variant) variant=$2 ;;
      --signed-release)
        [[ -n "$2" ]] || { echo "Missing signed APK path" >&2; exit 64; }
        case "$2" in /*) signed_release=$2 ;; *) signed_release="$PWD/$2" ;; esac
        ;;
      *) echo "Unknown verification mode: $1" >&2; exit 64 ;;
    esac
    ;;
  *) echo "Usage: $0 [--variant all|debug|qa|optimized | --signed-release APK]" >&2; exit 64 ;;
esac
case "$variant" in
  all|debug|qa|optimized) ;;
  *) echo "Unsupported variant: $variant" >&2; exit 64 ;;
esac
cd "$(dirname "$0")/../.."
umask 077
scratch=$(mktemp -d)
trap 'rm -rf -- "$scratch"' EXIT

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
  [[ -f "$apk" && -s "$apk" ]] || { echo "Missing APK: $apk" >&2; exit 1; }
  "$ZIPALIGN" -c -p -v 4 "$apk" >/dev/null
  "$APKSIGNER" verify --verbose --print-certs "$apk" >"$scratch/signature"
  grep -Eq '^Verified using v2 scheme .*: true$' "$scratch/signature"
  local signer_count
  signer_count=$(sed -n '/^Number of signers:/p' "$scratch/signature")
  [[ "$signer_count" == 'Number of signers: 1' ]] || { echo "APK must have exactly one signer" >&2; return 1; }
}

verify_no_canaries() {
  local apk=$1 canary
  unzip -p "$apk" | strings >"$scratch/strings"
  for canary in "${forbidden_canaries[@]}"; do
    if grep -Fq "$canary" "$scratch/strings"; then
      echo "forbidden canary found in $apk" >&2
      exit 1
    fi
  done
}

# Require literal app-level false for android:allowBackup and
# android:usesCleartextTraffic; absence is acceptable only for flags whose
# Android default is false. QA, unlike release/optimized, is debuggable.
verify_manifest() {
  "$AAPT2" dump xmltree --file AndroidManifest.xml "$1" >"$scratch/manifest"
  python3 - "$scratch/manifest" "$2" <<'PY'
import re
import sys
from pathlib import Path

mode = sys.argv[2]
required = {"allowBackup", "usesCleartextTraffic"}
flags = required | {"testOnly"} | ({"debuggable"} if mode == "release" else set())
tree = Path(sys.argv[1]).read_text()
stack, seen, applications = [], set(), 0
for line in tree.splitlines():
    node = re.match(r'^(\s*)E: (\S+)', line)
    if node:
        depth, name = len(node[1]), node[2]
        while stack and stack[-1][0] >= depth:
            stack.pop()
        stack.append((depth, name))
        if [item[1] for item in stack] == ["manifest", "application"]:
            applications += 1
        continue
    if [item[1] for item in stack] != ["manifest", "application"]:
        continue
    attr = re.match(r'^\s*A: (?:http://schemas.android.com/apk/res/)?android:(\w+)(?:\([^)]*\))?=(.*)$', line)
    if attr and attr[1] in flags:
        if attr[1] in seen or attr[2].strip() != "false":
            sys.exit(f"Unsafe or ambiguous application attribute: android:{attr[1]}")
        seen.add(attr[1])
if applications != 1 or not required.issubset(seen):
    sys.exit("Missing application or explicit backup/cleartext policy in the merged APK")
if mode == "release" and any(name in tree for name in (
    "ProtocolProbeActivity", "E2eControl", "androidx.activity.ComponentActivity",
)):
    sys.exit("Debug control or Compose test host found in release APK")
PY
}

verify_release_badging() {
  "$AAPT2" dump badging "$1" >"$scratch/badging"
  python3 - "$scratch/badging" <<'PY'
import re
import sys
from pathlib import Path

expected = re.findall(r"^versionName=(\d+\.\d+\.\d+)$", Path("version.properties").read_text(), re.M)
lines = Path(sys.argv[1]).read_text().splitlines()
package = [line for line in lines if line.startswith("package:")]
if (len(expected) != 1 or len(package) != 1 or not package[0].startswith("package: name='dev.junta.firmamobile' ")
        or f" versionName='{expected[0]}' " not in package[0] + " " or "application-label:'Firma Mobile'" not in lines):
    sys.exit("Release package, version or label does not match the project")
# Deliberately independent of the manifest: new direct or transitive grants need review.
allowed = {"android.permission." + name for name in (
    "INTERNET", "ACCESS_NETWORK_STATE", "ACCESS_COARSE_LOCATION", "POST_NOTIFICATIONS",
    "NFC", "RECEIVE_BOOT_COMPLETED", "HIDE_OVERLAY_WINDOWS", "USE_BIOMETRIC", "USE_FINGERPRINT",
)} | {"dev.junta.firmamobile.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"}
observed = set()
for line in lines:
    if line.startswith(("uses-permission", "uses-implied-permission")):
        entry = re.fullmatch(r"uses-(?:implied-)?permission(?:-sdk-(?:23|m))?: name='([^']+)'(?: .*)?", line)
        if not entry or entry[1] not in allowed:
            sys.exit("Unexpected permission declaration in APK: " + line)
        observed.add(entry[1])
if "android.permission.INTERNET" not in observed:
    sys.exit("Missing permission evidence for the portal APK")
PY
}

verify_debug() {
  verify_apk_signature "$DEBUG_APK"
  verify_no_canaries "$DEBUG_APK"
}
verify_qa() {
  verify_apk_signature "$QA_APK"
  verify_apk_signature "$TEST_APK"
  verify_manifest "$QA_APK" qa
  verify_no_canaries "$QA_APK"
}
verify_production_shape() {
  local apk=$1
  verify_release_badging "$apk"
  verify_manifest "$apk" release
  verify_no_canaries "$apk"
  python3 tools/verify_legal_bundle.py --apk "$apk"
}
verify_optimized() {
  verify_apk_signature "$OPTIMIZED_APK"
  verify_production_shape "$OPTIMIZED_APK"
}

if [[ -n "$signed_release" ]]; then
  verify_apk_signature "$signed_release"
  python3 tools/verify_daily_apk_signature.py --report "$scratch/signature" --expected config/signing/daily-cert-sha256.txt
  verify_production_shape "$signed_release"
  echo "Signed distribution APK verification passed"
else
  case "$variant" in
    all) verify_debug; verify_qa; verify_optimized ;;
    debug) verify_debug ;;
    qa) verify_qa ;;
    optimized) verify_optimized ;;
  esac
  echo "Android artifact verification passed ($variant)"
fi
