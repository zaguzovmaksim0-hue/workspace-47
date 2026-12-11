import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, writeFileSync, readFileSync, existsSync, rmSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { tmpdir } from 'node:os';
import { spawnSync } from 'node:child_process';

// Only fake adb/Gradle processes are invoked here. No physical or virtual
// Android device is connected by this contract test.
const script = join(dirname(fileURLToPath(import.meta.url)), '../run-android-instrumentation-ci.sh');
const fakeAdb = `#!${process.execPath}
const fs = require('node:fs');
const args = process.argv.slice(2);
fs.appendFileSync(process.env.CALLS, JSON.stringify(args) + '\\n');
if (args.join(' ') === '-e shell getprop ro.kernel.qemu') console.log(process.env.MOCK_QEMU);
else if (args.join(' ') === '-e shell svc power stayon true' && process.env.MOCK_CANNOT_WAKE !== 'true') fs.writeFileSync(process.env.WAKE_MARKER, 'awake');
else if (args.join(' ') === '-e shell dumpsys power') console.log('mWakefulness=' + (fs.existsSync(process.env.WAKE_MARKER) ? 'Awake' : 'Asleep'));
else if (args.at(-1) === 'dumpsys window | grep mCurrentFocus') console.log(process.env.MOCK_FOCUS || '');
else if (args.includes('dumpsys')) console.log('synthetic state');
else if (args.includes('exec-out')) process.stdout.write('synthetic screenshot');
else if (args.includes('get')) console.log('2147483647');
`;

function run(options, check) {
  const dir = mkdtempSync(join(tmpdir(), 'firma-harness-'));
  try {
    const bin = join(dir, 'bin'); mkdirSync(bin);
    writeFileSync(join(bin, 'adb'), fakeAdb, { mode: 0o755 });
    writeFileSync(join(bin, 'sleep'), `#!${process.execPath}\nprocess.exit(0);\n`, { mode: 0o755 });
    writeFileSync(join(dir, 'gradlew'), `#!${process.execPath}\nrequire('node:fs').writeFileSync(process.env.GRADLE_ARGS, JSON.stringify(process.argv.slice(2))); process.exit(Number(process.env.MOCK_GRADLE_EXIT));\n`, { mode: 0o755 });
    const env = { ...process.env, PATH: bin + ':' + process.env.PATH,
      GITHUB_ACTIONS: 'true', CI: 'true', VERIFY_REF: 'synthetic-test-head',
      MOCK_QEMU: '1', MOCK_GRADLE_EXIT: '0', W47_INSTRUMENTATION_SHARD: '', CALLS: join(dir, 'calls.jsonl'),
      WAKE_MARKER: join(dir, 'awake'), GRADLE_ARGS: join(dir, 'gradle-args.json'), ...options };
    const result = spawnSync('bash', [script], { cwd: dir, env, encoding: 'utf8', timeout: 20_000 });
    assert.equal(result.error, undefined);
    const calls = existsSync(env.CALLS) ? readFileSync(env.CALLS, 'utf8').trim().split('\n').filter(Boolean).map(JSON.parse) : [];
    check({ result, calls, dir, env, state: join(dir, 'app/build/outputs/instrumentation-device-state') });
  } finally { rmSync(dir, { recursive: true, force: true }); }
}

test('refuses ordinary environments without invoking adb', () => run({ GITHUB_ACTIONS: 'false' }, ({ result, calls }) => {
  assert.equal(result.status, 64); assert.deepEqual(calls, []);
}));
test('refuses physical devices before any state-changing command', () => run({ MOCK_QEMU: '0' }, ({ result, calls }) => {
  assert.equal(result.status, 65); assert.deepEqual(calls, [['-e', 'shell', 'getprop', 'ro.kernel.qemu']]);
}));
test('prepares emulator and runs all synthetic tests excluding only credential-gated real E2E', () => run({}, ({ result, calls, env, state }) => {
  assert.equal(result.status, 0, result.stderr);
  assert(calls.every(args => args[0] === '-e'));
  assert.deepEqual(JSON.parse(readFileSync(env.GRADLE_ARGS, 'utf8')), ['connectedQaAndroidTest', '-Pandroid.testInstrumentationRunnerArguments.notClass=dev.junta.firmamobile.RealE2eInstrumentedTest', '--no-daemon', '--console=plain']);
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
test('does not start tests when the emulator never becomes awake', () => run({ MOCK_CANNOT_WAKE: 'true' }, ({ result, env, state }) => {
  assert.equal(result.status, 66); assert.equal(existsSync(env.GRADLE_ARGS), false);
  assert.match(readFileSync(join(state, 'source.txt'), 'utf8'), /test_exit_code=66/);
}));


test('each configured AndroidJUnitRunner shard keeps the full synthetic selection', () => {
  for (const index of ['0', '1', '2', '3', '4', '5', '6', '7', '8', '9', '10', '11']) {
    run({ W47_INSTRUMENTATION_SHARD: index }, ({ result, env }) => {
      assert.equal(result.status, 0, result.stderr);
      const args = JSON.parse(readFileSync(env.GRADLE_ARGS, 'utf8'));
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
