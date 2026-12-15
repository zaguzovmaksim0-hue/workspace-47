"""Print non-android only for a proven safe, nonempty BASE_SHA...HEAD_SHA diff."""
import os
import re
import subprocess
import sys

NAMED_DOCS = {
    b"AGENTS.md", b"CHANGELOG.md", b"CONTEXT.md", b"CONTRIBUTING.md",
    b"README.md", b"README.en.md", b"SECURITY.md", b"ws024-relay/DEPLOYMENT.md",
}


def safe_path(path):
    # verifyPortableAapt2Configuration reads this document in the Android jobs.
    if path.lower() == b"docs/building-on-termux.md":
        return False
    # Match raw Git bytes, not normalized paths or newline-delimited names.
    # The tunnel harness builds cmd/ws024-relay-integration with internal/relay:
    # keep its shared sources and module files out of the standalone Go allowance.
    return path in NAMED_DOCS or any(re.fullmatch(pattern, path) for pattern in (
        rb"docs/(?:[A-Za-z0-9][A-Za-z0-9_-]*/)*[A-Za-z0-9][A-Za-z0-9_-]*\.md",
        rb"tools/tests/[A-Za-z_][A-Za-z0-9_]*\.py",
        rb"ws024-relay/cmd/ws024-relay/[A-Za-z0-9][A-Za-z0-9_]*\.go",
        rb"ws024-relay/internal/relay/[A-Za-z0-9][A-Za-z0-9_]*_test\.go",
    ))


def safe_diff(raw):
    # --no-renames makes every move a deletion AND an addition, regardless of
    # similarity, Git configuration or rename limits. Require complete -z pairs.
    if not raw.endswith(b"\0"):
        return False
    fields = raw[:-1].split(b"\0")
    if len(fields) % 2:
        return False
    for index in range(0, len(fields), 2):
        header, path = fields[index:index + 2]
        match = re.fullmatch(rb":(\d{6}) (\d{6}) ([0-9a-f]{40}) ([0-9a-f]{40}) ([ADM])", header)
        if not match or not safe_path(path):
            return False
        old, new, before, after, status = match.groups()
        if (old, new, status) not in {
            (b"000000", b"100644", b"A"),
            (b"100644", b"000000", b"D"),
            (b"100644", b"100644", b"M"),
        }:
            return False
        if (before == b"0" * 40) != (status == b"A") or (after == b"0" * 40) != (status == b"D"):
            return False
    return True


def git(*args):
    result = subprocess.run(
        ["git", "--no-replace-objects", *args], env=dict(os.environ, GIT_NO_LAZY_FETCH="1"),
        stdin=subprocess.DEVNULL, capture_output=True, check=True, timeout=30,
    )
    if result.stderr:
        raise ValueError("Unexpected Git diagnostics")
    return result.stdout


def non_android(args):
    if len(args) != 2 or not all(re.fullmatch(r"[0-9a-f]{40}", sha) for sha in args):
        return False
    base, head = args
    checkout = git("rev-parse", "--is-shallow-repository", "--show-object-format", "HEAD")
    if checkout != f"false\nsha1\n{head}\n".encode():
        return False
    if any(git("cat-file", "-t", sha) != b"commit\n" for sha in args):
        return False
    # Three-dot semantics, but never let Git choose among multiple best ancestors.
    ancestor = git("merge-base", "--all", base, head)
    if not re.fullmatch(rb"[0-9a-f]{40}\n", ancestor):
        return False
    return safe_diff(git(
        "diff-tree", "-r", "--no-commit-id", "--raw", "--no-abbrev", "-z", "--no-renames",
        "--no-relative", "--ignore-submodules=none", "--no-ext-diff", "--no-textconv",
        ancestor.decode().strip(), head, "--",
    ))


if __name__ == "__main__":
    try:
        skip = non_android(sys.argv[1:])
    except (OSError, ValueError, subprocess.SubprocessError):
        skip = False
    print("non-android" if skip else "full")
