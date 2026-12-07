"""Check trusted main test evidence for signing a specific commit."""
import json
import os
import subprocess
from datetime import datetime, timedelta, timezone

AGGREGATE_JOBS = frozenset({
    "Android emulator instrumentation",
    "Android release R8 startup smoke",
})
FULL_JOBS = frozenset({
    *AGGREGATE_JOBS,
    "Android instrumentation shard 0",
    "Android instrumentation shard 1",
    "Android instrumentation shard 2",
})
MAX_AGE = timedelta(hours=48)


def latest_run(runs, sha, event):
    eligible = [r for r in runs if r["head_branch"] == "main" and r["head_sha"] == sha and r["event"] == event]
    return max(eligible, key=lambda r: r["run_number"], default=None)


def green(row):
    return row is not None and row["status"] == "completed" and row["conclusion"] == "success"


def index_required_jobs(job_rows):
    matched = {}
    for job in job_rows:
        name = job.get("name")
        if name in FULL_JOBS:
            if name in matched:
                raise ValueError(f"Duplicate required CI job in evidence: {name}")
            matched[name] = job
    return matched


def require_evidence(ci, security, sha, jobs_for, now):
    if not all(green(latest_run(runs, sha, "push")) for runs in (ci, security)):
        raise ValueError("CI and Security push runs must pass on this main commit")
    candidates = sorted((r for r in ci if r["head_sha"] == sha and r["head_branch"] == "main"
                         and r["event"] in {"schedule", "workflow_dispatch"}),
                        key=lambda r: r["run_number"], reverse=True)
    for run in candidates:
        if run["status"] != "completed":
            raise ValueError("A newer full CI candidate is still in progress")
        jobs = index_required_jobs(jobs_for(run))
        if (run["event"] == "workflow_dispatch" and AGGREGATE_JOBS <= jobs.keys()
                and all(j["conclusion"] == "skipped" for j in jobs.values())):
            continue
        if not green(run) or jobs.keys() != FULL_JOBS or not all(green(j) for j in jobs.values()):
            raise ValueError("Latest full CI must pass all Android emulator jobs and shards")
        started = datetime.fromisoformat(run["run_started_at"].replace("Z", "+00:00"))
        if timedelta() <= now - started <= MAX_AGE:
            return run["id"]
        break
    raise ValueError("Run full CI with instrumentation on this main commit within 48 hours")


def rows(path, key):
    result = subprocess.run(["gh", "api", "--paginate", "--slurp", path],
                            capture_output=True, text=True, check=True)
    return [entry for page in json.loads(result.stdout) for entry in page[key]]


def main():
    repo = os.environ["GITHUB_REPOSITORY"]
    sha = os.environ["GITHUB_SHA"]
    root = f"repos/{repo}/actions"
    def runs(workflow):
        return rows(f"{root}/workflows/{workflow}/runs?branch=main&head_sha={sha}&per_page=100", "workflow_runs")

    def jobs(run):
        return rows(f"{root}/runs/{run['id']}/attempts/{run['run_attempt']}/jobs?per_page=100", "jobs")

    try:
        accepted = require_evidence(runs("ci.yml"), runs("security.yml"), sha, jobs, datetime.now(timezone.utc))
    except ValueError as exc:
        raise SystemExit(str(exc)) from exc
    print(f"Full CI accepted for {sha}: run {accepted}")


if __name__ == "__main__":
    main()
