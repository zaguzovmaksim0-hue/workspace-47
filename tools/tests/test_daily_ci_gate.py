import random
import unittest
from datetime import datetime, timedelta, timezone

from tools.verify_daily_ci import AGGREGATE_JOBS, FULL_JOBS, require_evidence


class DailyCiGateTest(unittest.TestCase):
    def setUp(self):
        self.now = datetime(2026, 11, 30, tzinfo=timezone.utc)
        self.push = self.run_row(1, "push")
        self.full = self.run_row(2, "schedule")
        self.jobs = [{"name": name, "status": "completed", "conclusion": "success"} for name in sorted(FULL_JOBS)]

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
        skipped_opt_out = [
            {"name": name, "status": "completed", "conclusion": "skipped"} for name in sorted(AGGREGATE_JOBS)
        ] + [{"name": "Android instrumentation shard ${{ matrix.shard }}", "status": "completed", "conclusion": "skipped"}]
        def jobs(run):
            return skipped_opt_out if run["id"] == 3 else self.jobs
        self.assertEqual(2, self.gate([self.push, optional, self.full], jobs))

    def test_newer_failure_pending_and_incomplete_jobs_block_signing(self):
        for changed in ({"conclusion": "failure"}, {"status": "in_progress", "conclusion": None}):
            with self.assertRaises(ValueError):
                self.gate([self.push, self.full, self.run_row(3, "schedule", **changed)])
        for jobs in (
            [],
            self.jobs[:1],
            [j for j in self.jobs if j["name"] != "Android instrumentation shard 2"],
            [dict(j, conclusion="skipped") if j["name"] == "Android instrumentation shard 1" else j for j in self.jobs],
            self.jobs + [{"name": "Android instrumentation shard 0", "status": "completed", "conclusion": "failure"}],
        ):
            with self.assertRaises(ValueError):
                self.gate([self.push, self.full], lambda r, candidate=jobs: candidate)

    def test_all_twelve_shards_are_required_individually(self):
        shards = {f"Android instrumentation shard {index}" for index in range(12)}
        self.assertEqual(shards | AGGREGATE_JOBS, FULL_JOBS)
        self.assertEqual(2, self.gate([self.push, self.full]))
        for name in sorted(shards):
            with self.subTest(shard=name), self.assertRaises(ValueError):
                self.gate([self.push, self.full], lambda r: [
                    j for j in self.jobs if j["name"] != name])
            for conclusion in ("failure", "skipped", "cancelled"):
                with self.subTest(shard=name, conclusion=conclusion), self.assertRaises(ValueError):
                    self.gate([self.push, self.full], lambda r: [
                        dict(j, conclusion=conclusion) if j["name"] == name else j
                        for j in self.jobs])
        for old_count in (3, 6):
            old_matrix = [j for j in self.jobs if j["name"] in AGGREGATE_JOBS
                          or j["name"] in {f"Android instrumentation shard {i}" for i in range(old_count)}]
            with self.subTest(old_count=old_count), self.assertRaises(ValueError):
                self.gate([self.push, self.full], lambda r, candidate=old_matrix: candidate)

    def test_freshness_sha_branch_and_push_security(self):
        for overrides in ({"head_sha": "other"}, {"head_branch": "fork"},
                          {"run_started_at": (self.now - timedelta(hours=48, seconds=1)).isoformat()},
                          {"run_started_at": (self.now + timedelta(seconds=1)).isoformat()}):
            with self.assertRaises(ValueError):
                self.gate([self.push, self.run_row(2, "schedule", **overrides)])
        self.assertEqual(2, self.gate([self.push, self.run_row(
            2, "schedule", run_started_at=(self.now - timedelta(hours=48)).isoformat())]))
        with self.assertRaises(ValueError):
            self.gate([self.full])
        with self.assertRaises(ValueError):
            self.gate([self.push, self.full], security=[self.push, self.run_row(3, "push", conclusion="failure")])

    def test_property_all_required_jobs_must_be_unique_and_green(self):
        rng = random.Random(470638)
        conclusions = ("success", "failure", "skipped", "cancelled", None)
        names = sorted(FULL_JOBS)
        for _ in range(150):
            chosen = [n for n in names if rng.random() > 0.1]
            rows = []
            for n in chosen:
                c = rng.choice(conclusions)
                rows.append({"name": n, "status": "completed" if c is not None else "in_progress", "conclusion": c})
            duplicated = rng.random() < 0.25 and bool(rows)
            if duplicated:
                rows.append(dict(rng.choice(rows)))
            should_pass = (not duplicated) and (set(chosen) == FULL_JOBS) and all(
                r["status"] == "completed" and r["conclusion"] == "success" for r in rows
            )
            if should_pass:
                self.assertEqual(2, self.gate([self.push, self.full], lambda r, candidate=rows: candidate))
            else:
                with self.assertRaises(ValueError):
                    self.gate([self.push, self.full], lambda r, candidate=rows: candidate)
