#!/usr/bin/env bash
set -euo pipefail

# This fixture preparation must never target a user's physical Android device.
[[ "${GITHUB_ACTIONS:-}" == "true" && "${CI:-}" == "true" ]] || {
  echo "This harness is restricted to the disposable GitHub Actions emulator." >&2
  exit 64
}
# Reject invalid shard configuration before any emulator access.
if [[ -n "${W47_INSTRUMENTATION_SHARD:-}" && ! "$W47_INSTRUMENTATION_SHARD" =~ ^([0-9]|1[01])$ ]]; then
  echo "Invalid W47_INSTRUMENTATION_SHARD: expected 0 through 11." >&2
  exit 64
fi
[[ "$(adb -e shell getprop ro.kernel.qemu | tr -d '\r')" == "1" ]] || {
  echo "Refusing to modify a non-emulator device." >&2
  exit 65
}

state_dir="app/build/outputs/instrumentation-device-state"
mkdir -p "$state_dir"
printf 'verify_ref=%s\n' "${VERIFY_REF:-unknown}" > "$state_dir/source.txt"
capture_state() {
  local stage="$1" service
  for service in power window display activity; do
    timeout 8s adb -e shell dumpsys "$service" > "$state_dir/$stage-$service.txt" 2>&1 || true
  done
  timeout 8s adb -e exec-out screencap -p > "$state_dir/$stage-screen.png" 2> "$state_dir/$stage-screen-error.txt" || true
}
finish() {
  local status=$?
  trap - EXIT
  set +e
  if [[ -n "${launcher_monitor_pid:-}" ]]; then
    kill "$launcher_monitor_pid" 2>/dev/null || true
    wait "$launcher_monitor_pid" 2>/dev/null || true
  fi
  printf 'test_exit_code=%s\n' "$status" >> "$state_dir/source.txt"
  capture_state after
  if (( status != 0 )); then
    # Retain host-side evidence even when the emulator itself has disappeared.
    free -m > "$state_dir/after-host-memory.txt" 2>&1 || true
    cat /sys/fs/cgroup/memory.events > "$state_dir/after-memory-events.txt" 2>/dev/null || true
    timeout 5s sudo -n dmesg --color=never 2>/dev/null | grep -iE 'out of memory|oom-kill|killed process|segfault.*(qemu|emulator)|(qemu|emulator).*segfault' | tail -30 > "$state_dir/after-emulator-kernel.txt" || true
  fi
  exit "$status"
}
trap finish EXIT
{
  printf 'persist.sys.locale='
  timeout 8s adb -e shell getprop persist.sys.locale
  printf 'ro.product.locale='
  timeout 8s adb -e shell getprop ro.product.locale
} > "$state_dir/device-locale.txt" 2>&1 || true
capture_state before

# Real-window tests require an awake, unlocked test device, not synthetic
# gestures injected behind its lock screen. App lifecycle/consent tests remain
# unchanged; no production permission or security check is disabled.
adb -e shell svc power stayon true
adb -e shell settings put system screen_off_timeout 2147483647
adb -e shell settings put system show_password 0
adb -e shell input keyevent KEYCODE_WAKEUP
adb -e shell wm dismiss-keyguard
for attempt in {1..10}; do
  adb -e shell dumpsys power > "$state_dir/ready-power.txt"
  if grep -q 'mWakefulness=Awake' "$state_dir/ready-power.txt"; then break; fi
  sleep 1
done
grep -q 'mWakefulness=Awake' "$state_dir/ready-power.txt" || {
  echo "The emulator did not reach the required awake state." >&2
  exit 66
}
adb -e shell settings get system screen_off_timeout > "$state_dir/screen-off-timeout.txt"
adb -e shell settings get global stay_on_while_plugged_in > "$state_dir/stay-on.txt"
capture_state ready

# The Google APIs image can leave its own launcher ANR window in front of every
# subsequent test Activity. Recover only this identified system package.
check_emulator_focus() {
  local focus
  focus=$(timeout 5s adb -e shell 'dumpsys window | grep mCurrentFocus') || return 0
  # An awake device can still have an Android system ANR consuming every gesture.
  # Never dismiss it or restart System UI. Fail the preflight with evidence instead.
  local system_anr='^[[:space:]]*mCurrentFocus=Window\{[[:xdigit:]]+ u0 Application Not Responding: (system|com\.android\.systemui)\}[[:space:]]*$'
  if [[ "$1" == ready && "$focus" =~ $system_anr ]]; then
    printf '%s\n' "$focus" > "$state_dir/system-anr.txt"
    echo "The disposable emulator has a focused system ANR before instrumentation." >&2
    return 67
  fi
  if [[ "$focus" =~ mCurrentFocus=Window\{[[:xdigit:]]+[[:space:]]u0[[:space:]]Application[[:space:]]Not[[:space:]]Responding:[[:space:]]com\.google\.android\.apps\.nexuslauncher\} ]]; then
    printf '%s %s\n' "$(date -u +%FT%TZ)" "$focus" >> "$state_dir/launcher-anr.txt"
    timeout 5s adb -e shell am force-stop --user 0 com.google.android.apps.nexuslauncher || true
  fi
}
check_emulator_focus ready
(
  sleep_pid=
  trap '[[ -n "$sleep_pid" ]] && kill "$sleep_pid" 2>/dev/null || true; exit 0' TERM INT
  while :; do
    sleep 3 &
    sleep_pid=$!
    wait "$sleep_pid" || break
    check_emulator_focus running
  done
) > "$state_dir/launcher-monitor.txt" 2>&1 &
launcher_monitor_pid=$!

# The workflow verifies the APK pair against VERIFY_REF and SHA256SUMS before boot.
apk_dir="${GITHUB_WORKSPACE:?}/ci-apks"
adb -e install -t "$apk_dir/app-qa.apk"
adb -e install -t "$apk_dir/app-qa-androidTest.apk"

# AndroidJUnitRunner partitions the same complete suite over fresh devices. Only the
# manual real-credential class is excluded. No failing test class or method is filtered.
shard_args=()
if [[ -n "${W47_INSTRUMENTATION_SHARD:-}" ]]; then
  shard_args=(-e numShards 12 -e shardIndex "$W47_INSTRUMENTATION_SHARD")
fi
printf 'instrumentation_scope=full\n' >> "$state_dir/source.txt"
python3 "$(dirname "$0")/ci/prebuilt_instrumentation.py" "$state_dir/instrumentation.log" \
  adb -e shell am instrument -w -r \
  -e notClass dev.junta.firmamobile.RealE2eInstrumentedTest "${shard_args[@]}" \
  dev.junta.firmamobile.test/androidx.test.runner.AndroidJUnitRunner
