"""Regression contract for nightly synthetic emulator verification."""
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
        builds = [(i, step) for i, step in enumerate(steps)
                  if 'assembleQa assembleQaAndroidTest' in step.get('run', '')]
        self.assertEqual(1, len(builds))
        index, step = builds[0]
        self.assertLess(index, emulator)
        self.assertNotIn('continue-on-error', step)
        self.assertNotIn('connectedQaAndroidTest', step['run'])


if __name__ == '__main__':
    unittest.main()
