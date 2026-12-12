import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, writeFileSync, readFileSync, existsSync, rmSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { tmpdir } from 'node:os';
import { execFileSync, spawnSync } from 'node:child_process';

// Only fake adb/Gradle processes are invoked here. No physical or virtual
// Android device is connected by this contract test.
const script = join(dirname(fileURLToPath(import.meta.url)), '../run-android-instrumentation-ci.sh');
// The full shard matrix launches this fake hundreds of times. Keep the real
// harness and every invocation, without starting a Node VM for each adb call.
const bash = execFileSync('bash', ['-c', 'printf %s "$BASH"'], { encoding: 'utf8' });
const fakeAdb = `#!${bash}
set -eu
printf '%s\\0' "$#" "$@" >> "$CALLS"
case "$*" in
  '-e shell getprop ro.kernel.qemu') printf '%s\\n' "$MOCK_QEMU" ;;
  '-e shell svc power stayon true')
    if [[ \${MOCK_CANNOT_WAKE:-} != true ]]; then : > "$WAKE_MARKER"; fi ;;
  '-e shell dumpsys power')
    if [[ -f "$WAKE_MARKER" ]]; then echo mWakefulness=Awake; else echo mWakefulness=Asleep; fi ;;
  '-e shell dumpsys window | grep mCurrentFocus')
    [[ "$#" == 3 && "$3" == 'dumpsys window | grep mCurrentFocus' ]] || exit 64
    printf '%s\\n' "\${MOCK_FOCUS:-}" ;;
  '-e shell dumpsys '*) echo 'synthetic state' ;;
  '-e exec-out '*) printf 'synthetic screenshot' ;;
  '-e shell settings get '*) echo 2147483647 ;;
esac
`;

// NUL cannot occur in argv. Count each call's arguments so spaces, quotes and
// even empty arguments stay distinct, and reject truncated recordings.
function readCalls(path) {
  if (!existsSync(path)) return [];
  const fields = readFileSync(path, 'utf8').split('\0');
  assert.equal(fields.pop(), '');
  const calls = [];
  for (let i = 0; i < fields.length;) {
    assert.match(fields[i], /^[1-9][0-9]*$/);
    const count = Number(fields[i++]);
    assert(Number.isSafeInteger(count) && count > 0 && i + count <= fields.length);
    calls.push(fields.slice(i, i + count));
    i += count;
  }
  return calls;
}

function gradleArguments(path) {
  const invocations = readCalls(path);
  assert.equal(invocations.length, 1, 'expected exactly one Gradle invocation');
  return invocations[0];
}

function run(options, check) {
  const dir = mkdtempSync(join(tmpdir(), 'firma-harness-'));
  try {
    const bin = join(dir, 'bin'); mkdirSync(bin);
    writeFileSync(join(bin, 'adb'), fakeAdb, { mode: 0o755 });
    writeFileSync(join(bin, 'sleep'), `#!${bash}\nexit 0\n`, { mode: 0o755 });
    writeFileSync(join(dir, 'gradlew'), `#!${bash}
set -eu
printf '%s\\0' "$#" "$@" >> "$GRADLE_ARGS"
exit "$MOCK_GRADLE_EXIT"
`, { mode: 0o755 });
    const env = { ...process.env, PATH: bin + ':' + process.env.PATH,
      GITHUB_ACTIONS: 'true', CI: 'true', VERIFY_REF: 'synthetic-test-head',
      MOCK_QEMU: '1', MOCK_GRADLE_EXIT: '0', W47_INSTRUMENTATION_SHARD: '', CALLS: join(dir, 'calls.bin'),
      WAKE_MARKER: join(dir, 'awake'), GRADLE_ARGS: join(dir, 'gradle-args.bin'), ...options };
    const result = spawnSync('bash', [script], { cwd: dir, env, encoding: 'utf8', timeout: 20_000 });
    assert.equal(result.error, undefined);
    const calls = readCalls(env.CALLS);
    check({ result, calls, dir, env, state: join(dir, 'app/build/outputs/instrumentation-device-state') });
  } finally { rmSync(dir, { recursive: true, force: true }); }
}

test('the fake preserves exact adb arguments across calls and rejects partial records', () => {
  const dir = mkdtempSync(join(tmpdir(), 'firma-adb-args-'));
  try {
    const adb = join(dir, 'adb');
    const calls = join(dir, 'calls.bin');
    writeFileSync(adb, fakeAdb, { mode: 0o755 });
    const expected = [['-e', 'shell', 'embedded space', '', 'á\n"'], ['-e', 'shell', 'next']];
    for (const args of expected) execFileSync(adb, args, { env: { ...process.env, CALLS: calls } });
    assert.deepEqual(readCalls(calls), expected);
    assert.throws(() => gradleArguments(calls), /exactly one Gradle invocation/);
    writeFileSync(calls, '2\0one\0');
    assert.throws(() => readCalls(calls), assert.AssertionError);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test('refuses ordinary environments without invoking adb', () => run({ GITHUB_ACTIONS: 'false' }, ({ result, calls }) => {
  assert.equal(result.status, 64); assert.deepEqual(calls, []);
}));
test('refuses physical devices before any state-changing command', () => run({ MOCK_QEMU: '0' }, ({ result, calls }) => {
  assert.equal(result.status, 65); assert.deepEqual(calls, [['-e', 'shell', 'getprop', 'ro.kernel.qemu']]);
}));
test('prepares emulator and runs all synthetic tests excluding only credential-gated real E2E', () => run({}, ({ result, calls, env, state }) => {
  assert.equal(result.status, 0, result.stderr);
  assert(calls.every(args => args[0] === '-e'));
  assert.deepEqual(gradleArguments(env.GRADLE_ARGS), ['connectedQaAndroidTest', '-Pandroid.testInstrumentationRunnerArguments.notClass=dev.junta.firmamobile.RealE2eInstrumentedTest', '--no-daemon', '--console=plain']);
  assert.match(readFileSync(join(state, 'before-power.txt'), 'utf8'), /Asleep/);
  assert.match(readFileSync(join(state, 'ready-power.txt'), 'utf8'), /Awake/);
  assert.match(readFileSync(join(state, 'after-power.txt'), 'utf8'), /Awake/);
  assert.match(readFileSync(join(state, 'source.txt'), 'utf8'), /test_exit_code=0/);
}));
test('preserves the failing Gradle exit code while capturing diagnostics', () => run({ MOCK_GRADLE_EXIT: '37' }, ({ result, state }) => {
  assert.equal(result.status, 37); assert(existsSync(join(state, 'after-window.txt')));
  assert.match(readFileSync(join(state, 'source.txt'), 'utf8'), /test_exit_code=37/);
}));
test('only a focused Pixel Launcher ANR is recovered on the disposable emulator', () => {
  for (const [focus, expected] of [
    ['Application Not Responding: com.google.android.apps.nexuslauncher', true],
    ['Application Not Responding: dev.junta.firmamobile', false],
    ['com.google.android.apps.nexuslauncher/.NexusLauncherActivity', false],
  ]) {
    run({ MOCK_FOCUS: 'mCurrentFocus=Window{51c16c9 u0 ' + focus + '}' }, ({ result, calls, state }) => {
      assert.equal(result.status, 0, result.stderr);
      assert.equal(calls.some(args => args.join(' ') === '-e shell am force-stop --user 0 com.google.android.apps.nexuslauncher'), expected);
      assert.equal(existsSync(join(state, 'launcher-anr.txt')), expected);
    });
  }
});
test('a focused system ANR stops the shard before Gradle without dismissing or restarting anything', () => {
  for (const process of ['system', 'com.android.systemui']) {
    const focus = '  mCurrentFocus=Window{a465d74 u0 Application Not Responding: ' + process + '}\r';
    run({ MOCK_FOCUS: focus }, ({ result, calls, env, state }) => {
      assert.equal(result.status, 67);
      assert.match(result.stderr, /system ANR/);
      assert.equal(existsSync(env.GRADLE_ARGS), false);
      assert.equal(calls.some(args => args.includes('force-stop')), false);
      assert.equal(readFileSync(join(state, 'system-anr.txt'), 'utf8').trim(), focus.trim());
      assert.match(readFileSync(join(state, 'source.txt'), 'utf8'), /test_exit_code=67/);
      assert(existsSync(join(state, 'after-window.txt')));
    });
  }
});

test('a normal System UI window or a lookalike package does not trigger the system ANR guard', () => {
  for (const label of ['com.android.systemui/.StatusBar', 'Application Not Responding: com.android.systemui.example']) {
    run({ MOCK_FOCUS: 'mCurrentFocus=Window{123 u0 ' + label + '}' }, ({ result, calls, env }) => {
      assert.equal(result.status, 0, result.stderr);
      assert.equal(gradleArguments(env.GRADLE_ARGS)[0], 'connectedQaAndroidTest');
      assert.equal(calls.some(args => args.includes('force-stop')), false);
    });
  }
});

test('does not start tests when the emulator never becomes awake', () => run({ MOCK_CANNOT_WAKE: 'true' }, ({ result, env, state }) => {
  assert.equal(result.status, 66); assert.equal(existsSync(env.GRADLE_ARGS), false);
  assert.match(readFileSync(join(state, 'source.txt'), 'utf8'), /test_exit_code=66/);
}));


test('each configured AndroidJUnitRunner shard keeps the full synthetic selection', () => {
  for (const index of ['0', '1', '2', '3', '4', '5', '6', '7', '8', '9', '10', '11']) {
    run({ W47_INSTRUMENTATION_SHARD: index }, ({ result, env }) => {
      assert.equal(result.status, 0, result.stderr);
      const args = gradleArguments(env.GRADLE_ARGS);
      assert.deepEqual(args, ['connectedQaAndroidTest',
        '-Pandroid.testInstrumentationRunnerArguments.notClass=dev.junta.firmamobile.RealE2eInstrumentedTest',
        '-Pandroid.testInstrumentationRunnerArguments.numShards=12',
        '-Pandroid.testInstrumentationRunnerArguments.shardIndex=' + index,
        '--no-daemon', '--console=plain']);
    });
  }
});

test('rejects invalid shard indices before adb or Gradle', () => {
  for (const index of ['12', '-1', '20', '01', 'x', ' 5', '5 ']) {
    run({ W47_INSTRUMENTATION_SHARD: index }, ({ result, calls, env }) => {
      assert.equal(result.status, 64);
      assert.match(result.stderr, /expected 0 through 11/);
      assert.deepEqual(calls, []);
      assert.equal(existsSync(env.GRADLE_ARGS), false);
    });
  }
});
