"""Check trusted main test evidence for signing a specific commit."""
import json
import os
import re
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
    "Android instrumentation shard 3",
    "Android instrumentation shard 4",
    "Android instrumentation shard 5",
})
UNEXPANDED_SHARD = "Android instrumentation shard ${{ matrix.shard }}"
MAX_AGE = timedelta(hours=48)


def latest_run(runs, sha, event):
    eligible = [r for r in runs if r["head_branch"] == "main" and r["head_sha"] == sha and r["event"] == event]
    return max(eligible, key=lambda r: r["run_number"], default=None)


def green(row):
    return row is not None and row["status"] == "completed" and row["conclusion"] == "success"


def index_required_jobs(job_rows):
    matched = {}
    for job in job_rows:
        if not isinstance(job, dict) or not isinstance(job.get("name"), str):
            raise ValueError("Malformed CI job metadata")
        name = job["name"]
        if name in FULL_JOBS or name == UNEXPANDED_SHARD:
            if not isinstance(job.get("status"), str) or "conclusion" not in job:
                raise ValueError(f"Malformed CI job metadata: {name}")
            if name in matched:
                raise ValueError(f"Duplicate required CI job in evidence: {name}")
            matched[name] = job
    return matched


def require_evidence(ci, security, sha, jobs_for, now):
    for rows_for_workflow in (ci, security):
        if not isinstance(rows_for_workflow, list) or not all(
                isinstance(row, dict) and isinstance(row.get("head_sha"), str)
                and isinstance(row.get("head_branch"), str) and isinstance(row.get("event"), str)
                and type(row.get("id")) is int and row["id"] > 0
                and type(row.get("run_number")) is int and row["run_number"] > 0
                and "conclusion" in row and isinstance(row.get("status"), str) for row in rows_for_workflow):
            raise ValueError("Malformed CI run metadata")
    if not all(green(latest_run(runs, sha, "push")) for runs in (ci, security)):
        raise ValueError("CI and Security push runs must pass on this main commit")
    candidates = sorted((r for r in ci if r["head_sha"] == sha and r["head_branch"] == "main"
                         and r["event"] in {"schedule", "workflow_dispatch"}),
                        key=lambda r: r["run_number"], reverse=True)
    for run in candidates:
        if run["status"] != "completed":
            raise ValueError("A newer full CI candidate is still in progress")
        jobs = index_required_jobs(jobs_for(run))
        # A cancelled/failed run can also have skipped jobs. It is not proof that
        # the maintainer opted out; never fall back past such a newer attempt.
        # GitHub can omit an unexpanded matrix or return its literal placeholder.
        # A partial expanded matrix is not evidence of an intentional opt-out.
        opt_out_shapes = (AGGREGATE_JOBS, AGGREGATE_JOBS | {UNEXPANDED_SHARD}, FULL_JOBS)
        if (run["event"] == "workflow_dispatch" and green(run) and jobs.keys() in opt_out_shapes
                and all(j["status"] == "completed" and j["conclusion"] == "skipped" for j in jobs.values())):
            continue
        if not green(run) or jobs.keys() != FULL_JOBS or not all(green(j) for j in jobs.values()):
            raise ValueError("Latest full CI must pass all Android emulator jobs and shards")
        timestamp = run.get("run_started_at")
        if not isinstance(timestamp, str):
            raise ValueError("Missing full CI start time")
        started = datetime.fromisoformat(timestamp.replace("Z", "+00:00"))
        if started.tzinfo is None:
            raise ValueError("Full CI start time is missing its UTC offset")
        if timedelta() <= now - started <= MAX_AGE:
            return run["id"]
        break
    raise ValueError("Run full CI with instrumentation on this main commit within 48 hours")


def rows(path, key):
    result = subprocess.run(["gh", "api", "--paginate", "--slurp", path],
                            capture_output=True, text=True, check=True, timeout=90)
    try:
        pages = json.loads(result.stdout)
    except (json.JSONDecodeError, RecursionError) as exc:
        raise ValueError("Malformed paginated GitHub evidence") from exc
    if (not isinstance(pages, list) or not pages or not all(isinstance(page, dict)
            and isinstance(page.get(key), list) and all(isinstance(row, dict) for row in page[key])
            for page in pages)):
        raise ValueError("Malformed paginated GitHub evidence")
    return [entry for page in pages for entry in page[key]]


def main():
    repo = os.environ.get("GITHUB_REPOSITORY", "")
    sha = os.environ.get("GITHUB_SHA", "")
    if (not re.fullmatch(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+", repo)
            or any(part in (".", "..") for part in repo.split("/"))
            or not re.fullmatch(r"[a-f0-9]{40}(?:[a-f0-9]{24})?", sha)):
        raise SystemExit("Invalid repository or commit identity")
    root = f"repos/{repo}/actions"
    def runs(workflow):
        return rows(f"{root}/workflows/{workflow}/runs?branch=main&head_sha={sha}&per_page=100", "workflow_runs")

    def jobs(run):
        if type(run.get('run_attempt')) is not int or run['run_attempt'] <= 0:
            raise ValueError("Missing CI run attempt")
        return rows(f"{root}/runs/{run['id']}/attempts/{run['run_attempt']}/jobs?per_page=100", "jobs")

    try:
        accepted = require_evidence(runs("ci.yml"), runs("security.yml"), sha, jobs, datetime.now(timezone.utc))
    except (ValueError, OSError, subprocess.SubprocessError) as exc:
        raise SystemExit(str(exc)) from exc
    print(f"Full CI accepted for {sha}: run {accepted}")


if __name__ == "__main__":
    main()
