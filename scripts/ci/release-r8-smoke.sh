#!/usr/bin/env bash
set -euo pipefail

readonly PACKAGE_NAME=dev.junta.firmamobile
readonly OUTPUT_DIR=app/build/outputs/release-smoke
readonly READY_RESOURCE_ID=jfm-brand-title

# Existing one-argument form is the startup smoke. This opt-in, separate lane
# builds an actual minified release + matching test APK, not the normal QA suite.
# From the project root on a clean disposable Android emulator:
# ANDROID_SERIAL=emulator-5554 bash scripts/ci/release-r8-smoke.sh --crypto-r8
if [[ ${1:-} == --crypto-r8 ]]; then
  [[ $# == 1 && -n ${ANDROID_SERIAL:-} ]] || { echo 'Set ANDROID_SERIAL to a clean disposable emulator' >&2; exit 2; }
  sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
  signer="$sdk/build-tools/36.0.0/apksigner"
  [[ -x ./gradlew && -x "$signer" ]] || { echo 'Requires the repository root, Android SDK and build-tools 36.0.0' >&2; exit 2; }
  device=(adb -s "$ANDROID_SERIAL")
  qemu=$("${device[@]}" shell getprop ro.kernel.qemu | tr -d '\r')
  [[ "$qemu" == 1 ]] || { echo 'Refusing to install a test APK anywhere except an emulator' >&2; exit 2; }
  test_package="$PACKAGE_NAME.test"
  for pkg in "$PACKAGE_NAME" "$test_package"; do
    existing=$("${device[@]}" shell pm list packages "$pkg" | tr -d '\r')
    if grep -Fqx "package:$pkg" <<< "$existing"; then
      echo "Use a clean emulator: refusing to replace existing $pkg" >&2; exit 2
    fi
  done

  umask 077
  scratch_root=${RUNNER_TEMP:-${TMPDIR:-"$HOME/.cache/firma-release-smoke"}}
  mkdir -p "$scratch_root" "$OUTPUT_DIR"
  scratch=$(mktemp -d "$scratch_root/crypto-r8.XXXXXXXX")
  result_dir=$(mktemp -d "$OUTPUT_DIR/crypto-results.XXXXXXXX")
  installed_app=0
  installed_test=0
  crypto_cleanup() {
    local status=$?
    trap - EXIT
    if ((installed_test)); then "${device[@]}" uninstall "$test_package" >/dev/null || true; fi
    if ((installed_app)); then "${device[@]}" uninstall "$PACKAGE_NAME" >/dev/null || true; fi
    rm -rf -- "$scratch"
    exit "$status"
  }
  trap crypto_cleanup EXIT

  export W47_CRYPTO_SMOKE_WORK
  W47_CRYPTO_SMOKE_WORK=$(cd "$scratch" && pwd)
  export JFM_RELEASE_STORE_FILE="$W47_CRYPTO_SMOKE_WORK/disposable.p12"
  export JFM_RELEASE_STORE_PASSWORD=disposable-crypto-smoke
  export JFM_RELEASE_KEY_PASSWORD=$JFM_RELEASE_STORE_PASSWORD JFM_RELEASE_KEY_ALIAS=ci-only
  keytool -genkeypair -storetype PKCS12 -keystore "$JFM_RELEASE_STORE_FILE" -alias "$JFM_RELEASE_KEY_ALIAS" \
    -keyalg RSA -keysize 2048 -validity 2 -dname 'CN=Disposable Crypto Smoke' \
    -storepass:env JFM_RELEASE_STORE_PASSWORD -keypass:env JFM_RELEASE_KEY_PASSWORD -noprompt

  # AGP selects only one testBuildType per invocation. Use finalizeDsl solely
  # for this build; never add a production keep rule or change QA source sets in git.
  mkdir "$scratch/test-source"
  cp app/src/androidTest/java/dev/junta/firmamobile/ReleaseCryptoSmokeInstrumentedTest.kt "$scratch/test-source/"
  # Error Prone's CLASS-retained IncompatibleModifiers annotation refers to a
  # JDK compiler type absent on Android. Suppress only that type in test R8.
  printf '%s\n' \
    '-keep class dev.junta.firmamobile.ReleaseCryptoSmokeInstrumentedTest { *; }' \
    '-dontwarn javax.lang.model.element.Modifier' >"$scratch/test-only.pro"
  cat >"$scratch/release-test.init.gradle" <<'GROOVY'
beforeProject { p ->
    if (p.path == ':app') {
        def work = new File(System.getenv('W47_CRYPTO_SMOKE_WORK'))
        p.layout.buildDirectory.set(new File(work, 'build'))
        p.pluginManager.withPlugin('com.android.application') {
            p.extensions.getByName('androidComponents').finalizeDsl { dsl ->
                def release = dsl.buildTypes.getByName('release')
                if (!release.minifyEnabled || release.debuggable) {
                    throw new GradleException('Crypto smoke requires minified, non-debuggable release')
                }
                dsl.testBuildType = 'release'
                def tests = dsl.sourceSets.getByName('androidTest')
                tests.java.directories.clear()
                tests.kotlin.directories.clear()
                tests.kotlin.directories.add(new File(work, 'test-source').absolutePath)
                tests.assets.directories.clear()
                release.testProguardFile(new File(work, 'test-only.pro'))
            }
        }
    }
}
GROOVY
  ./gradlew --no-configuration-cache --init-script "$scratch/release-test.init.gradle" \
    -PJFM_RELEASE_STORE_FILE="$JFM_RELEASE_STORE_FILE" -PJFM_RELEASE_KEY_ALIAS="$JFM_RELEASE_KEY_ALIAS" \
    -PJFM_RELEASE_STORE_PASSWORD="$JFM_RELEASE_STORE_PASSWORD" -PJFM_RELEASE_KEY_PASSWORD="$JFM_RELEASE_KEY_PASSWORD" \
    :app:assembleRelease :app:assembleReleaseAndroidTest
  release_apk="$scratch/build/outputs/apk/release/app-release.apk"
  mapping="$scratch/build/outputs/mapping/release/mapping.txt"
  test_dir="$scratch/build/outputs/apk/androidTest/release"
  shopt -s nullglob
  test_apks=("$test_dir"/*.apk)
  [[ -s "$release_apk" && -s "$mapping" && ${#test_apks[@]} == 1 ]] || { echo 'Missing unique release APK, test APK or R8 mapping' >&2; exit 1; }
  grep -Fqx '# compiler: R8' "$mapping" || { echo 'Mapping is not from R8' >&2; exit 1; }
  # The test runner must share the disposable signer with the non-debuggable app.
  "$signer" sign --ks "$JFM_RELEASE_STORE_FILE" --ks-key-alias "$JFM_RELEASE_KEY_ALIAS" \
    --ks-pass env:JFM_RELEASE_STORE_PASSWORD --key-pass env:JFM_RELEASE_KEY_PASSWORD \
    --out "$scratch/instrumentation.apk" "${test_apks[0]}"
  "$signer" verify "$release_apk"
  "$signer" verify "$scratch/instrumentation.apk"
  apk_sha=$(sha256sum "$release_apk" | cut -d' ' -f1)
  printf '%s  app-release.apk\n' "$apk_sha" >"$result_dir/artifacts.sha256"
  sha256sum "$mapping" | sed 's@  .*@  mapping.txt@' >>"$result_dir/artifacts.sha256"
  "${device[@]}" install -t "$release_apk"
  installed_app=1
  "${device[@]}" install -t "$scratch/instrumentation.apk"
  installed_test=1
  timeout 240s "${device[@]}" shell am instrument -w -r \
    -e class dev.junta.firmamobile.ReleaseCryptoSmokeInstrumentedTest \
    -e releaseApkSha256 "$apk_sha" "$test_package/androidx.test.runner.AndroidJUnitRunner" \
    | tr -d '\r' | tee "$result_dir/instrumentation.txt"
  python3 - "$result_dir/instrumentation.txt" <<'PY'
import pathlib, sys
expected = {"detachedCadesAcceptsOnlyTheOriginalPayload", "padesPreservesThePdfPrefixAndDetectsAChangedSignedByte",
            "externallyDetachedXadesRequiresTheMatchingOriginalWithoutNetwork",
            "pkcs12ImportRejectsWrongPasswordAndMalformedBytes", "importedEcKeysRoundTripInAllThreeContainersAndRejectWrongAlgorithms",
            "pkcs12ImportRejectsUnsupportedSecp256k1"}
seen = []
method = None
lines = pathlib.Path(sys.argv[1]).read_text().splitlines()
for line in lines:
    if line.startswith("INSTRUMENTATION_STATUS: test="):
        method = line.partition("test=")[2]
    if line.startswith("INSTRUMENTATION_STATUS_CODE: "):
        code = line.partition(": ")[2]
        if code == "0":
            seen.append(method)
        elif code != "1":
            sys.exit("Instrumentation failed or skipped a test: " + line)
        method = None
if sorted(seen) != sorted(expected) or "OK (6 tests)" not in lines or "INSTRUMENTATION_CODE: -1" not in lines:
    sys.exit("Missing release crypto PASS evidence; see instrumentation.txt")
PY
  printf 'Release R8 crypto smoke: RSA and all three EC curves, PKCS12 and container checks passed; evidence: %s\n' "$result_dir"
  exit 0
fi


APK_PATH=${1:-}
UI_CHECK=unavailable
DIAGNOSTICS_SAVED=0
LOGCAT_AVAILABLE=1

mkdir -p "$OUTPUT_DIR"
rm -f "$OUTPUT_DIR/ui.xml" "$OUTPUT_DIR/ui-attempt.xml"
: > "$OUTPUT_DIR/uiautomator-dump.log"

fail() {
  printf 'Release R8 smoke failed: %s\n' "$*" >&2
  exit 1
}

collect_diagnostics() {
  local window_dump
  timeout 10s adb logcat -d >"$OUTPUT_DIR/logcat.txt" 2>&1 || LOGCAT_AVAILABLE=0
  timeout 10s adb logcat -d -b crash >"$OUTPUT_DIR/crash-buffer.txt" 2>&1 || LOGCAT_AVAILABLE=0
  window_dump=$(timeout 8s adb shell dumpsys window 2>&1 || true)
  if ! printf '%s\n' "$window_dump" | grep -E 'mCurrentFocus|mFocusedApp' >"$OUTPUT_DIR/dumpsys-window.txt"; then
    printf '%s\n' "$window_dump" >"$OUTPUT_DIR/dumpsys-window.txt"
  fi
  DIAGNOSTICS_SAVED=1
}

on_exit() {
  local status=$?
  trap - EXIT
  if ((DIAGNOSTICS_SAVED == 0)); then
    collect_diagnostics || true
  fi
  exit "$status"
}
trap on_exit EXIT

check_ui() {
  local attempt="$1" remote check_status
  remote="/sdcard/release-r8-ui-$$-${attempt}.xml"
  rm -f "$OUTPUT_DIR/ui-attempt.xml"
  if ! (timeout 8s adb shell rm -f "$remote" &&
        timeout 12s adb shell uiautomator dump "$remote" &&
        timeout 8s adb pull "$remote" "$OUTPUT_DIR/ui-attempt.xml"
       ) >>"$OUTPUT_DIR/uiautomator-dump.log" 2>&1; then
    timeout 5s adb shell rm -f "$remote" >>"$OUTPUT_DIR/uiautomator-dump.log" 2>&1 || true
    return 1
  fi
  timeout 5s adb shell rm -f "$remote" >>"$OUTPUT_DIR/uiautomator-dump.log" 2>&1 || true
  check_status=0
  python3 - "$OUTPUT_DIR/ui-attempt.xml" "$PACKAGE_NAME" "$READY_RESOURCE_ID" >>"$OUTPUT_DIR/uiautomator-dump.log" 2>&1 <<'PY' || check_status=$?
import sys
import xml.etree.ElementTree as ET

path, package, resource_id = sys.argv[1:]
try:
    root = ET.parse(path).getroot()
except (ET.ParseError, OSError) as exc:
    sys.exit(f"Invalid UI hierarchy: {exc}")
nodes = list(root.iter("node"))
if root.tag != "hierarchy" or not nodes:
    sys.exit("Invalid UI hierarchy: expected a hierarchy with nodes")
matches = [node for node in nodes if node.get("package") == package and
           node.get("resource-id") == resource_id]
if len(matches) != 1:
    print(f"Expected exactly one ready node ({package}, {resource_id}); found {len(matches)}")
    sys.exit(2)
PY
  if ((check_status == 0 || check_status == 2)); then
    mv "$OUTPUT_DIR/ui-attempt.xml" "$OUTPUT_DIR/ui.xml"
    UI_CHECK=missing-marker
  fi
  ((check_status == 0))
}

[[ $# -eq 1 && -n "$APK_PATH" ]] || fail "usage: $0 <release-apk>"
[[ -s "$APK_PATH" ]] || fail "release APK is missing or empty: $APK_PATH"

adb install -r "$APK_PATH" || fail "could not install release APK: $APK_PATH"
adb logcat -c || fail "could not clear logcat before launch"
adb shell am start -W -n "$PACKAGE_NAME/.MainActivity" || fail "could not start MainActivity"

focus_deadline=$((SECONDS + 60))
focused_window=
while ((SECONDS < focus_deadline)); do
  focused_window=$(timeout 5s adb shell dumpsys window 2>/dev/null | grep -E 'mCurrentFocus' || true)
  if [[ "$focused_window" == *"$PACKAGE_NAME/"* ]]; then
    break
  fi
  sleep 2
done
[[ "$focused_window" == *"$PACKAGE_NAME/"* ]] || fail "MainActivity did not receive window focus within 60 seconds"

sleep 20
for attempt in 1 2 3; do
  printf 'UI hierarchy attempt %s\n' "$attempt" >> "$OUTPUT_DIR/uiautomator-dump.log"
  if check_ui "$attempt"; then
    UI_CHECK=ready
    break
  fi
  if ((attempt < 3)); then sleep 2; fi
done
collect_diagnostics

pid=$(timeout 8s adb shell pidof "$PACKAGE_NAME" 2>/dev/null | tr -d '\r' || true)
[[ -n "$pid" ]] || fail "app process is not running after startup"

if ! grep -Fq "$PACKAGE_NAME/" "$OUTPUT_DIR/dumpsys-window.txt"; then
  fail "MainActivity lost window focus after startup; see dumpsys-window.txt"
fi

if grep -Fq "$PACKAGE_NAME" "$OUTPUT_DIR/crash-buffer.txt"; then
  fail "crash buffer contains an entry for $PACKAGE_NAME"
fi

if grep -F -A 8 'FATAL EXCEPTION' "$OUTPUT_DIR/logcat.txt" | grep -F "Process: $PACKAGE_NAME," >/dev/null; then
  fail "logcat contains a FATAL EXCEPTION for $PACKAGE_NAME"
fi

((LOGCAT_AVAILABLE == 1)) || fail "could not collect startup crash diagnostics"

case "$UI_CHECK" in
  ready) ;;
  missing-marker) fail "ready resource-id '$READY_RESOURCE_ID' not found for $PACKAGE_NAME; see ui.xml" ;;
  *) fail "no valid UI hierarchy after 3 attempts; see uiautomator-dump.log" ;;
esac

printf 'Release R8 startup smoke passed for %s\n' "$PACKAGE_NAME"
