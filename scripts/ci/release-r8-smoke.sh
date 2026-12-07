#!/usr/bin/env bash
set -euo pipefail

readonly PACKAGE_NAME=dev.junta.firmamobile
readonly OUTPUT_DIR=app/build/outputs/release-smoke
readonly READY_RESOURCE_ID=jfm-brand-title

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
