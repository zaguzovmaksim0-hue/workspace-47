#!/usr/bin/env bash
set -euo pipefail

# This fixture preparation must never target a user's physical Android device.
[[ "${GITHUB_ACTIONS:-}" == "true" && "${CI:-}" == "true" ]] || {
  echo "This harness is restricted to the disposable GitHub Actions emulator." >&2
  exit 64
}
[[ "$(adb -e shell getprop ro.kernel.qemu | tr -d '\r')" == "1" ]] || {
  echo "Refusing to modify a non-emulator device." >&2
  exit 65
}

state_dir="app/build/outputs/instrumentation-device-state"
mkdir -p "$state_dir"
printf 'verify_ref=%s\n' "${VERIFY_REF:-unknown}" > "$state_dir/source.txt"
# Stream before running Gradle, since the AVD may disappear before the EXIT trap.
timeout 42m adb -e logcat -T 1 -b main -b system -b crash -b events -v threadtime \
  > "$state_dir/live-logcat.txt" 2> "$state_dir/live-logcat-error.txt" &
logcat_pid=$!
host_trace_pid=
if [[ "${RUNNER_OS:-}" == Linux && -n "${GITHUB_RUN_ID:-}" ]]; then
  # No command lines or environment variables: retain only process presence,
  # RSS and host memory for the interval before an unexpected disconnect.
  timeout 42m bash -c '
    while :; do
      date -u +%FT%TZ
      ps -eo pid,stat,rss,comm | awk "\$4 ~ /^(qemu-system|emulator|adb)/"
      awk "/^(MemAvailable|SwapFree):/" /proc/meminfo
      awk "\$1 == \"oom_kill\"" /proc/vmstat
      if [ -r /sys/fs/cgroup/memory.events ]; then cat /sys/fs/cgroup/memory.events; fi
      sleep 10
    done
  ' > "$state_dir/live-host-processes.txt" 2>&1 &
  host_trace_pid=$!
fi
capture_host() {
  local stage="$1"
  awk '/^(MemTotal|MemAvailable|SwapTotal|SwapFree):/' /proc/meminfo > "$state_dir/$stage-host-memory.txt" || true
}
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
  printf 'test_exit_code=%s\ntest_exit_at=%s\n' "$status" "$(date -u +%FT%TZ)" >> "$state_dir/source.txt"
  timeout 8s adb devices -l > "$state_dir/after-adb-devices.txt" 2>&1 || true
  timeout 8s adb -e logcat -d -b crash > "$state_dir/after-crash-buffer.txt" 2>&1 || true
  capture_host after
  if [[ "${RUNNER_OS:-}" == Linux ]] && ((status != 0)); then
    timeout 5s sudo -n dmesg > "$state_dir/after-host-kernel.txt" 2>&1 || true
  fi
  capture_state after
  kill "$logcat_pid" 2>/dev/null || true
  wait "$logcat_pid" 2>/dev/null || true
  if [[ -n "$host_trace_pid" ]]; then
    kill "$host_trace_pid" 2>/dev/null || true
    wait "$host_trace_pid" 2>/dev/null || true
  fi
  exit "$status"
}
trap finish EXIT
capture_host before
{
  printf 'persist.sys.locale='
  timeout 8s adb -e shell getprop persist.sys.locale
  printf 'ro.product.locale='
  timeout 8s adb -e shell getprop ro.product.locale
} > "$state_dir/device-locale.txt" 2>&1 || true
capture_state before

# A build can leave the fresh AVD idle for several minutes. The subsequent
# real-window tests require an awake, unlocked test device, not synthetic
# gestures injected behind its lock screen. App lifecycle/consent tests remain
# unchanged; no production permission or security check is disabled.
adb -e shell svc power stayon true
adb -e shell settings put system screen_off_timeout 2147483647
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

# Do not mask the Gradle exit status. The sole synthetic-run exclusion is the
# separate manual-only credential-gated RealE2eInstrumentedTest, which is run
# by scripts/ci/run-real-e2e.sh; all synthetic tests and real exit codes remain.
# Diagnostics run on both success and failure so a lost-focus regression can be
# investigated directly.
if [[ "${JFM_SIGNING_CONFIRMATION_ONLY:-false}" == true ]]; then
  printf 'instrumentation_scope=signing-confirmation-only\n' >> "$state_dir/source.txt"
  ./gradlew connectedQaAndroidTest '-Pandroid.testInstrumentationRunnerArguments.class=dev.junta.firmamobile.SigningConfirmationInstrumentedTest#unknownTlsRequestCanUnlockWithoutReplacingTheBrowserOrAutoApproving' --no-daemon --console=plain
  exit 0
fi
printf 'instrumentation_scope=full\n' >> "$state_dir/source.txt"
./gradlew connectedQaAndroidTest -Pandroid.testInstrumentationRunnerArguments.notClass=dev.junta.firmamobile.RealE2eInstrumentedTest --no-daemon --console=plain
