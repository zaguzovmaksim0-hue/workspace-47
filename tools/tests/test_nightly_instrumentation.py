"""Regression contract for nightly synthetic emulator verification."""
import os
import subprocess
import tempfile
import unittest
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parents[2]


class NightlyInstrumentationTest(unittest.TestCase):
    def setUp(self):
        self.source = (ROOT / '.github/workflows/ci.yml').read_text()
        self.workflow = yaml.load(self.source, Loader=yaml.BaseLoader)

    def test_nightly_schedule_uses_off_peak_utc(self):
        self.assertEqual([{'cron': '23 2 * * *'}], self.workflow['on']['schedule'])
        manual = self.workflow['on']['workflow_dispatch']['inputs']['run_instrumentation']
        self.assertEqual('false', manual['default'])
        self.assertEqual('boolean', manual['type'])

    def test_only_schedule_or_explicit_manual_input_enables_both_emulator_jobs(self):
        expected = "${{ github.event_name == 'schedule' || (github.event_name == 'workflow_dispatch' && inputs.run_instrumentation) }}"
        for job_id in ('android-instrumented-shards', 'android-release-r8-smoke'):
            job = self.workflow['jobs'][job_id]
            self.assertEqual(expected, job['if'])
            self.assertNotIn('continue-on-error', job)
            self.assertNotIn('environment', job)
            self.assertNotIn('secrets.', str(job))

    def test_instrumentation_status_requires_all_twelve_shards(self):
        jobs = self.workflow['jobs']
        matrix = jobs['android-instrumented-shards']
        self.assertEqual(
            [str(index) for index in range(12)],
            matrix['strategy']['matrix']['shard'],
        )
        self.assertEqual('12', matrix['strategy']['max-parallel'])
        self.assertEqual('60', matrix['timeout-minutes'])
        self.assertEqual('false', matrix['strategy']['fail-fast'])
        self.assertEqual('${{ matrix.shard }}', matrix['env']['W47_INSTRUMENTATION_SHARD'])
        gate = jobs['android-instrumented']
        self.assertEqual('Android emulator instrumentation', gate['name'])
        self.assertEqual('android-instrumented-shards', gate['needs'])
        condition = "github.event_name == 'schedule' || (github.event_name == 'workflow_dispatch' && inputs.run_instrumentation)"
        self.assertEqual("${{ always() && (" + condition + ") }}", gate['if'])
        step, = gate['steps']
        self.assertEqual('${{ needs.android-instrumented-shards.result }}', step['env']['SHARDS_RESULT'])
        self.assertEqual('test "$SHARDS_RESULT" = success', step['run'])
        self.assertNotIn('continue-on-error', gate)
        self.assertNotIn('continue-on-error', step)

    def test_nightly_and_manual_runs_do_not_cancel_main_push_verification(self):
        self.assertEqual('ci-${{ github.workflow }}-${{ github.event_name }}-${{ github.ref }}', self.workflow['concurrency']['group'])
        self.assertEqual('true', self.workflow['concurrency']['cancel-in-progress'])

    def test_existing_synthetic_harness_and_exact_commit_remain_in_use(self):
        job = self.workflow['jobs']['android-instrumented-shards']
        scripts = [step.get('with', {}).get('script') for step in job['steps']]
        self.assertIn('bash scripts/run-android-instrumentation-ci.sh', scripts)
        self.assertEqual({'contents': 'read'}, self.workflow['permissions'])
        for job_id in ('android-instrumented-shards', 'android-release-r8-smoke'):
            checkout = self.workflow['jobs'][job_id]['steps'][0]
            self.assertEqual('${{ env.VERIFY_REF }}', checkout['with']['ref'])
            self.assertEqual('false', checkout['with']['persist-credentials'])

    def test_qa_apks_compile_before_the_emulator_consumes_runner_memory(self):
        steps = self.workflow['jobs']['android-instrumented-shards']['steps']
        emulator = next(i for i, step in enumerate(steps)
                        if step.get('uses', '').startswith('ReactiveCircus/android-emulator-runner@'))
        self.assertEqual('android-qa-apks', self.workflow['jobs']['android-instrumented-shards']['needs'])
        producer = self.workflow['jobs']['android-qa-apks']['steps']
        builds = [(i, step) for i, step in enumerate(producer)
                  if 'assembleQa assembleQaAndroidTest' in step.get('run', '')]
        self.assertEqual(1, len(builds))
        index, step = builds[0]
        self.assertNotIn('continue-on-error', step)
        self.assertNotIn('connectedQaAndroidTest', step['run'])
        self.assertEqual(1, self.source.count("assembleQa assembleQaAndroidTest"))
        self.assertIn("verify-android-artifacts.sh --variant qa", producer[index + 1]["run"])
        stage, upload = producer[-2:]
        for item in (stage, upload):
            self.assertEqual(self.workflow['jobs']['android-instrumented-shards']['if'],
                             "${{ " + item['if'] + " }}")
        self.assertTrue(upload['uses'].startswith('actions/upload-artifact@'))
        self.assertEqual('ci-apks/', upload['with']['path'])
        self.assertEqual('error', upload['with']['if-no-files-found'])
        self.assertEqual('1', upload['with']['retention-days'])
        download, verify = steps[1:3]
        self.assertLess(steps.index(verify), emulator)
        self.assertEqual("actions/download-artifact@9000827ccba6bdab643e8b6fd33ac0654aef8333", download['uses'])
        self.assertEqual('android-instrumentation-apks-${{ env.VERIFY_REF }}', upload['with']['name'])
        self.assertEqual({'name': upload['with']['name'], 'path': 'ci-apks', 'digest-mismatch': 'error'},
                         download['with'])
        for item in (step, producer[index + 1], download, verify):
            self.assertNotIn('if', item)
            self.assertNotIn('continue-on-error', item)

    def test_shard_fails_closed_on_missing_or_tampered_pair_or_wrong_commit(self):
        jobs = self.workflow["jobs"]
        stage = jobs["android-qa-apks"]["steps"][-2]["run"]
        verify = jobs["android-instrumented-shards"]["steps"][2]["run"]
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            expected_sha = "a" * 40
            different_sha = "a" * 39 + "b"
            outputs = root / "app/build/outputs/apk"
            for path in ("qa/app-qa.apk", "androidTest/qa/app-qa-androidTest.apk", "qa/SOURCE_COMMIT.txt"):
                path = outputs / path
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(expected_sha + "\n" if path.suffix == ".txt" else path.name)

            def run(script, verify_ref=expected_sha):
                env = os.environ.copy()
                if verify_ref is None:
                    env.pop("VERIFY_REF", None)
                else:
                    env["VERIFY_REF"] = verify_ref
                return subprocess.run(["bash", "-c", script], cwd=root, timeout=5,
                                      env=env, capture_output=True)

            self.assertEqual(0, run(stage).returncode)
            pair = root / "ci-apks"
            names = {"app-qa.apk", "app-qa-androidTest.apk", "SOURCE_COMMIT.txt", "SHA256SUMS"}
            self.assertEqual(names, {p.name for p in pair.iterdir()})
            # A valid, intact pair from a different commit must still fail.
            self.assertEqual(0, run("cd ci-apks && sha256sum --check --strict SHA256SUMS").returncode)
            self.assertEqual(0, run(verify).returncode)
            mismatch = run(verify, different_sha)
            self.assertNotEqual(0, mismatch.returncode)
            self.assertIn(b"SOURCE_COMMIT.txt", mismatch.stderr + mismatch.stdout)
            # Even a matching provenance file cannot make a missing or malformed ref valid.
            source = pair / "SOURCE_COMMIT.txt"
            for ref in (None, "", "a" * 39, "a" * 41, "g" * 40, "a" * 39 + "\n"):
                with self.subTest(verify_ref=ref):
                    source.write_text((ref or "") + "\n")
                    invalid = run(verify, ref)
                    self.assertNotEqual(0, invalid.returncode)
                    self.assertIn(b"VERIFY_REF must be", invalid.stderr)
            source.write_text(expected_sha + "\n")
            self.assertEqual(0, run(verify, expected_sha).returncode)
            for name in names:
                path = pair / name
                data = path.read_bytes()
                path.unlink()
                self.assertNotEqual(0, run(verify).returncode)
                path.write_bytes(data + b"junk")
                self.assertNotEqual(0, run(verify).returncode)
                path.write_bytes(data)


if __name__ == '__main__':
    unittest.main()
