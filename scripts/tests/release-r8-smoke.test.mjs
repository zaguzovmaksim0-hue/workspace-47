import test from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';

const script = fileURLToPath(new URL('../ci/release-r8-smoke.sh', import.meta.url));
const fakeAdb = `#!${process.execPath}
const fs = require('node:fs');
const args = process.argv.slice(2);
const kind = process.env.SMOKE_FIXTURE;
const state = process.env.SMOKE_STATE;
const dump = args.join(' ');
const packageName = 'dev.junta.firmamobile';
if (dump === 'shell dumpsys window') {
  const count = fs.existsSync(state) ? Number(fs.readFileSync(state, 'utf8')) : 0;
  if (kind === 'focus-lost-after-dump' && count > 0) {
    console.log('mCurrentFocus=Window{999 com.android.launcher3/.Launcher}');
  } else {
    console.log('mCurrentFocus=Window{123 ' + packageName + '/.MainActivity}');
  }
}
else if (dump === 'shell pidof ' + packageName) console.log('123');
else if (dump.startsWith('shell uiautomator dump ')) {
  const count = (fs.existsSync(state) ? Number(fs.readFileSync(state, 'utf8')) : 0) + 1;
  fs.writeFileSync(state, String(count));
  if (kind === 'no-dump' || (kind === 'retry' && count === 1)) process.exit(1);
  // UIAutomator can also return success without producing a file.
} else if (args[0] === 'pull') {
  if (kind === 'no-file') process.exit(1);
  const target = kind === 'wrong-package' ? 'other.app' : packageName;
  const marker = kind === 'no-marker' ? 'catalog-startup-failed' : 'jfm-brand-title';
  const node = '<node package="' + target + '" resource-id="' + marker + '" text="Firma Mobile"/>';
  fs.writeFileSync(args[2], kind === 'malformed' ? '<hierarchy><node' :
    kind === 'duplicate-marker' ? '<hierarchy>' + node + node + '</hierarchy>' :
    '<hierarchy>' + node + '</hierarchy>');
} else if (dump === 'logcat -d' && kind === 'fatal') {
  console.log('FATAL EXCEPTION: main\\nProcess: ' + packageName + ', PID: 123');
}
`;

function run(fixture, check) {
  const dir = mkdtempSync(join(tmpdir(), 'firma-release-smoke-'));
  try {
    const bin = join(dir, 'bin');
    mkdirSync(bin);
    writeFileSync(join(bin, 'adb'), fakeAdb, { mode: 0o755 });
    writeFileSync(join(bin, 'sleep'), '#!/usr/bin/env bash\nexit 0\n', { mode: 0o755 });
    writeFileSync(join(dir, 'fixture.apk'), 'synthetic; never installed on a device');
    const state = join(dir, 'attempts.txt');
    const result = spawnSync('bash', [script, 'fixture.apk'], {
      cwd: dir,
      env: { ...process.env, PATH: bin + ':' + process.env.PATH, SMOKE_FIXTURE: fixture, SMOKE_STATE: state },
      encoding: 'utf8', timeout: 20_000,
    });
    assert.equal(result.error, undefined);
    check(result, existsSync(state) ? Number(readFileSync(state, 'utf8')) : 0);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

test('accepts the ready resource ID in a valid UI hierarchy', () => run('ready', (result, attempts) => {
  assert.equal(result.status, 0, result.stderr);
  assert.equal(attempts, 1);
}));
test('retrieves a fresh UI hierarchy after a failed first dump', () => run('retry', (result, attempts) => {
  assert.equal(result.status, 0, result.stderr);
  assert.equal(attempts, 2);
}));
for (const fixture of ['no-dump', 'no-file', 'malformed']) {
  test('rejects an unavailable hierarchy: ' + fixture, () => run(fixture, (result, attempts) => {
    assert.notEqual(result.status, 0);
    assert.match(result.stderr, /no valid UI hierarchy after 3 attempts/);
    assert.equal(attempts, 3);
  }));
}
for (const fixture of ['no-marker', 'wrong-package', 'duplicate-marker']) {
  test('rejects a hierarchy without the expected app marker: ' + fixture, () => run(fixture, (result, attempts) => {
    assert.notEqual(result.status, 0);
    assert.match(result.stderr, /ready resource-id 'jfm-brand-title' not found/);
    assert.equal(attempts, 3);
  }));
}
test('fails when MainActivity loses window focus after the UI dump', () => run('focus-lost-after-dump', result => {
  assert.notEqual(result.status, 0);
  assert.match(result.stderr, /lost window focus after startup/);
}));
test('still fails on a fatal app crash with a valid marker', () => run('fatal', result => {
  assert.notEqual(result.status, 0);
  assert.match(result.stderr, /FATAL EXCEPTION/);
}));
