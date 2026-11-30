import unittest
from datetime import datetime, timedelta, timezone

from tools.verify_daily_ci import FULL_JOBS, require_evidence


class DailyCiGateTest(unittest.TestCase):
    def setUp(self):
        self.now = datetime(2026, 11, 30, tzinfo=timezone.utc)
        self.push = self.run_row(1, "push")
        self.full = self.run_row(2, "schedule")
        self.jobs = [{"name": name, "status": "completed", "conclusion": "success"} for name in FULL_JOBS]

    def run_row(self, number, event, **overrides):
        return dict({"id": number, "run_number": number, "event": event, "head_branch": "main",
                     "head_sha": "abc", "status": "completed", "conclusion": "success",
                     "run_started_at": self.now.isoformat()}, **overrides)

    def gate(self, ci, job_list=None, security=None):
        return require_evidence(ci, [self.push] if security is None else security, "abc",
                                job_list or (lambda r: self.jobs), self.now)

    def test_both_full_run_events_and_a_skipped_optional_dispatch(self):
        for event in ("workflow_dispatch", "schedule"):
            run = self.run_row(2, event)
            self.assertEqual(2, self.gate([self.push, run]))
        optional = self.run_row(3, "workflow_dispatch")
        def jobs(run):
            return [dict(j, conclusion="skipped") for j in self.jobs] if run["id"] == 3 else self.jobs
        self.assertEqual(2, self.gate([self.push, optional, self.full], jobs))

    def test_newer_failure_pending_and_incomplete_jobs_block_signing(self):
        for changed in ({"conclusion": "failure"}, {"status": "in_progress", "conclusion": None}):
            with self.assertRaises(ValueError):
                self.gate([self.push, self.full, self.run_row(3, "schedule", **changed)])
        for jobs in ([], self.jobs[:1], [self.jobs[0], dict(self.jobs[1], conclusion="skipped")]):
            with self.assertRaises(ValueError):
                self.gate([self.push, self.full], lambda r: jobs)

    def test_freshness_sha_branch_and_push_security(self):
        for overrides in ({"head_sha": "other"}, {"head_branch": "fork"},
                          {"run_started_at": (self.now - timedelta(hours=49)).isoformat()},
                          {"run_started_at": (self.now + timedelta(hours=1)).isoformat()}):
            with self.assertRaises(ValueError):
                self.gate([self.push, self.run_row(2, "schedule", **overrides)])
        with self.assertRaises(ValueError):
            self.gate([self.full])
        with self.assertRaises(ValueError):
            self.gate([self.push, self.full], security=[self.push, self.run_row(3, "push", conclusion="failure")])
