"""Set a bounded JVM budget for Android unit jobs, not device builds."""

import os
from pathlib import Path

MIN_MEMORY = 12 * 1024**3
MIN_CPUS = 4


def worker_count(hosted, cpus, memory, cpu_max, memory_max):
    """Keep headroom for Gradle (4 GiB), Kotlin, Android tooling and the OS."""
    if not hosted or cpus < MIN_CPUS or memory < MIN_MEMORY:
        return 1
    try:
        quota, period = cpu_max.split()
        if int(period) <= 0 or (quota != "max" and int(quota) < MIN_CPUS * int(period)):
            return 1
        if memory_max != "max" and int(memory_max) < MIN_MEMORY:
            return 1
    except ValueError:
        return 1
    return 2


def hosted_worker_count(root=Path("/sys/fs/cgroup"), membership=Path("/proc/self/cgroup")):
    if os.getenv("GITHUB_ACTIONS") != "true" or os.getenv("RUNNER_ENVIRONMENT") != "github-hosted":
        return 1
    try:
        cpus = len(os.sched_getaffinity(0))
        memory = os.sysconf("SC_PAGE_SIZE") * os.sysconf("SC_PHYS_PAGES")
        # A hosted VM may have no limits at the cgroup v2 root. Inspect
        # effective caps at every level, not just the runner's leaf group.
        path = next(line[3:] for line in membership.read_text().splitlines()
                    if line.startswith("0::/"))
        group = (root / path.lstrip("/")).resolve()
        if not group.is_relative_to(root) or not group.is_dir():
            return 1
        while True:
            cpu = group / "cpu.max"
            ram = group / "memory.max"
            if worker_count(True, cpus, memory,
                            cpu.read_text().strip() if cpu.exists() else "max 100000",
                            ram.read_text().strip() if ram.exists() else "max") == 1:
                return 1
            if group == root:
                return 2
            group = group.parent
    except (AttributeError, OSError, StopIteration, ValueError):
        return 1


def main():
    home = Path(os.getenv("GRADLE_USER_HOME") or Path.home() / ".gradle")
    home.mkdir(parents=True, exist_ok=True)
    with (home / "gradle.properties").open("a", encoding="utf-8") as properties:
        properties.write("org.gradle.jvmargs=-Xmx4g -Dfile.encoding=UTF-8\n")
    workers = hosted_worker_count()
    with Path(os.environ["GITHUB_ENV"]).open("a", encoding="utf-8") as env:
        env.write(f"W47_CI_TEST_FORKS={workers}\n")
    print(f"Android unit test JVMs: {workers} (2 GiB each)")


if __name__ == "__main__":
    main()
