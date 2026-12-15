"""Run the scope CLI on real commit graphs in disposable, local Git repositories."""
import os
from pathlib import Path
import runpy
import subprocess
import sys
import tempfile
import unittest

import yaml

SCRIPT = Path(__file__).resolve().parents[2] / "scripts/ci/android-pr-scope.py"


class AndroidPrScopeTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.repo = Path(directory.name)
        # Never inherit a caller's GIT_DIR, index, config or object database.
        self.env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
        self.env.update(GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_NOSYSTEM="1")
        self.git("init", "-q", "--template=", "--object-format=sha1")
        self.git("config", "user.name", "Scope fixture")
        self.git("config", "user.email", "scope@example.invalid")
        self.blob = self.git("hash-object", "-w", "--stdin", data=b"fixture")
        self.changed = self.git("hash-object", "-w", "--stdin", data=b"changed")
        self.base = self.commit({"README.md": self.blob})

    def git(self, *args, data=None):
        return subprocess.run(
            ["git", *args], input=data, cwd=self.repo, env=self.env, check=True,
            capture_output=True, timeout=10,
        ).stdout.decode("ascii").strip()

    def commit(self, files, *parents):
        # Build the entire tree directly so byte paths, symlinks, executable bits and
        # gitlinks are real Git entries independent of filesystem checkout behavior.
        self.git("read-tree", "--empty")
        entries = bytearray()
        for name, entry in files.items():
            mode, oid = entry if isinstance(entry, tuple) else ("100644", entry)
            entries += f"{mode} {oid}\t".encode() + os.fsencode(name) + b"\0"
        self.git("update-index", "-z", "--index-info", data=entries)
        args = [arg for parent in parents for arg in ("-p", parent)]
        commit = self.git("commit-tree", self.git("write-tree"), *args, "-m", "fixture")
        self.git("update-ref", "HEAD", commit)
        return commit

    def assert_scope(self, expected, *args, **env):
        result = subprocess.run(
            [sys.executable, str(SCRIPT), *args], cwd=self.repo, env={**self.env, **env},
            capture_output=True, timeout=10,
        )
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual((expected + "\n").encode(), result.stdout, result.stderr)
        self.assertEqual(b"", result.stderr)

    def test_workflow_uses_the_base_policy_even_if_the_pr_replaces_it(self):
        workflow = SCRIPT.parents[2] / ".github/workflows/ci.yml"
        jobs = yaml.load(workflow.read_text(), Loader=yaml.BaseLoader)["jobs"]
        scope = jobs["android-scope"]
        self.assertNotIn("if", scope)
        self.assertEqual({"scope": "${{ steps.classify.outputs.scope }}"}, scope["outputs"])
        checkout, classify = scope["steps"]
        self.assertEqual("github.event_name == 'pull_request'", checkout["if"])
        self.assertEqual("0", checkout["with"]["fetch-depth"])
        self.assertEqual("classify", classify["id"])
        self.assertNotIn("if", classify)
        self.assertEqual("${{ github.event.pull_request.base.sha }}", classify["env"]["BASE_SHA"])

        policy = "scripts/ci/android-pr-scope.py"
        trusted = self.git("hash-object", "-w", "--stdin", data=SCRIPT.read_bytes())
        unsafe = self.git("hash-object", "-w", "--stdin", data=b'print("non-android")')
        base = self.commit({policy: trusted}, self.base)
        docs = self.commit({policy: trusted, "docs/guide.md": self.blob}, base)
        attack = self.commit({policy: unsafe, "app/build.gradle.kts": self.changed}, base)
        for event, before, head, expected in (
            ("pull_request", base, docs, "non-android"),
            ("pull_request", base, attack, "full"),
            ("pull_request", self.base, attack, "full"),
            ("push", base, docs, "full"),
            ("schedule", base, docs, "full"),
            ("workflow_dispatch", base, docs, "full"),
        ):
            with self.subTest(event=event, head=head), tempfile.TemporaryDirectory() as temp:
                self.git("reset", "--hard", head)
                output = Path(temp) / "output"
                subprocess.run(
                    ["bash", "-c", classify["run"]], cwd=self.repo, check=True,
                    env=dict(self.env, GITHUB_EVENT_NAME=event, BASE_SHA=before, VERIFY_REF=head,
                             RUNNER_TEMP=temp, GITHUB_OUTPUT=str(output)), timeout=10,
                )
                self.assertEqual(f"scope={expected}\n", output.read_text())

    def test_allowlisted_additions_modifications_and_deletions_can_mix(self):
        files = dict.fromkeys((
            "AGENTS.md", "CHANGELOG.md", "CONTEXT.md", "CONTRIBUTING.md", "README.en.md",
            "SECURITY.md", "docs/README.md", "docs/adr/0001-example.md",
            "docs/superpowers/plans/2026-01-01-example.md", "tools/tests/test_policy.py",
            "tools/tests/helpers.py", "ws024-relay/DEPLOYMENT.md",
            "ws024-relay/cmd/ws024-relay/main.go", "ws024-relay/cmd/ws024-relay/main_test.go",
            "ws024-relay/internal/relay/server_test.go",
        ), self.blob)
        head = self.commit({**files, "README.md": self.changed}, self.base)
        self.assert_scope("non-android", self.base, head)
        deletion = self.commit({"README.md": self.changed}, head)
        self.assert_scope("non-android", head, deletion)

    def test_one_unreviewed_path_always_requires_android(self):
        for path in (
            "docs/building-on-termux.md", "docs/BUILDING-ON-TERMUX.md", "docs/input.json",
            "docs/compatibility/snapshots/data.jsonl", "docs/script.sh", "docs/build.gradle.kts",
            "UNKNOWN.md", "NOTICE", "LICENSE", "results/B/report.md", "app/README.md",
            "app/src/main/Main.kt", "app/src/test/Test.kt", "app/src/main/assets/legal/a.txt",
            "gradlew", "gradle.properties", "version.properties", "build.gradle.kts",
            "settings.gradle.kts", "gradle/libs.versions.toml", "config/site_profiles_v1.json",
            ".gitignore", ".gitattributes", ".github/workflows/ci.yml", "scripts/ci/android-pr-scope.py",
            "scripts/ci/verify-android-artifacts.sh", "tools/bootstrap-termux-aapt2.sh",
            "tools/verify_legal_bundle.py", "tools/collect_runtime_license_evidence.py",
            "tools/tests/fixtures/test_data.py", "tools/tests/input.json", "tools/tests.py",
            "tools/tests_bad/test_policy.py", "tools/requirements.txt", "tools/ws024_tunnel_harness.py",
            "ws024-relay/go.mod", "ws024-relay/go.sum", "ws024-relay/internal/relay/server.go",
            "ws024-relay/internal/relay/integration_stage.go", "ws024-relay/cmd/ws024-relay-integration/main.go",
            "ws024-relay/deploy/verify-outer-tls.sh", "ws024-relay/unknown/test.go",
        ):
            with self.subTest(path=path):
                head = self.commit({"README.md": self.changed, path: self.blob}, self.base)
                self.assert_scope("full", self.base, head)

    def test_unsafe_names_are_not_split_decoded_normalized_or_echoed(self):
        for path in (
            "docs/.hidden.md", "docs/-option.md", "docs/odd name.md", "docs/a\\b.md",
            "docs/a\tb.md", "docs/a.md\ndocs/b.md", "docs/a.md\r::warning::message.md",
            "docs/a.md\n", "docs/$(touch injected).md", "docs/а.md", b"docs/\xff.md",
            "tools/tests/x\ntest_safe.py", "ws024-relay/internal/relay/a\rb_test.go",
        ):
            with self.subTest(path=path):
                head = self.commit({"README.md": self.blob, path: self.changed}, self.base)
                self.assert_scope("full", self.base, head)
                self.assertFalse((self.repo / "injected").exists())

    def test_each_end_of_a_rename_must_be_safe(self):
        self.git("config", "diff.renames", "copies")
        for old, new, expected in (
            ("docs/old.md", "docs/new.md", "non-android"),
            ("app/src/main/Main.kt", "docs/new.md", "full"),
            ("docs/old.md", "app/src/main/Main.kt", "full"),
            ("docs/building-on-termux.md", "docs/old.md", "full"),
            ("docs/old.md", "docs/building-on-termux.md", "full"),
        ):
            with self.subTest(old=old, new=new):
                base = self.commit({old: self.blob}, self.base)
                head = self.commit({new: self.blob}, base)
                self.assert_scope(expected, base, head)

    def test_nonregular_or_executable_entries_on_either_side_force_full(self):
        self.git("config", "diff.ignoreSubmodules", "all")
        for mode, oid in (("120000", self.blob), ("100755", self.blob), ("160000", self.base)):
            special = {"docs/guide.md": (mode, oid)}
            regular = {"docs/guide.md": self.blob}
            for before, after in (({}, special), (special, {}), (regular, special), (special, regular)):
                with self.subTest(mode=mode, before=before, after=after):
                    base = self.commit({"README.md": self.blob, **before}, self.base)
                    head = self.commit({"README.md": self.changed, **after}, base)
                    self.assert_scope("full", base, head)

    def test_three_dot_diff_excludes_base_only_changes_but_not_equal_edits_on_both_sides(self):
        branch = {"app/main.kt": self.blob, "README.md": self.blob}
        base = self.commit(branch, self.base)
        docs = self.commit({"README.md": self.changed}, self.base)
        self.assert_scope("non-android", base, docs)
        head = self.commit({**branch, "README.md": self.changed}, docs)
        self.assert_scope("full", base, head)

    def test_no_diff_unrelated_history_shallow_history_and_multiple_merge_bases_are_full(self):
        self.assert_scope("full", self.base, self.base)
        empty = self.commit({"README.md": self.blob}, self.base)
        self.assert_scope("full", self.base, empty)
        unrelated = self.commit({"docs/unrelated.md": self.blob})
        self.assert_scope("full", self.base, unrelated)
        left = self.commit({"docs/left.md": self.blob}, self.base)
        right = self.commit({"docs/right.md": self.blob}, self.base)
        base = self.commit({"docs/base.md": self.blob}, left, right)
        head = self.commit({"docs/head.md": self.blob}, right, left)
        self.assertEqual({left, right}, set(self.git("merge-base", "--all", base, head).splitlines()))
        self.assert_scope("full", base, head)
        (self.repo / ".git/shallow").write_text(self.base + "\n")
        self.assert_scope("full", left, head)

    def test_requires_exact_commit_ids_and_the_checked_out_head(self):
        head = self.commit({"README.md": self.changed}, self.base)
        self.git("tag", "-a", "tag", "-m", "fixture", self.base)
        tag = self.git("rev-parse", "tag")
        for bad in ("", "HEAD", "HEAD^", "--help", "--output=injected", "0" * 40, "f" * 40,
                    self.base[:12], self.base + "\n", self.base + ";touch injected", tag, self.blob):
            with self.subTest(bad=bad):
                self.assert_scope("full", bad, head)
                self.assert_scope("full", self.base, bad)
        for args in ((), (head,), (self.base, head, "extra")):
            self.assert_scope("full", *args)
        self.assertFalse((self.repo / "injected").exists())
        self.assert_scope("full", self.base, head, PATH="")
        self.commit({"app/main.kt": self.changed}, head)
        self.assert_scope("full", self.base, head)

    def test_local_replacement_objects_cannot_hide_an_android_change(self):
        docs = self.commit({"README.md": self.changed}, self.base)
        head = self.commit({"app/main.kt": self.blob}, self.base)
        self.git("replace", head, docs)
        self.assert_scope("full", self.base, head)

    def test_incomplete_or_malformed_raw_records_never_authorize_a_skip(self):
        safe_diff = runpy.run_path(str(SCRIPT))["safe_diff"]
        head = self.commit({"README.md": self.changed}, self.base)
        record = self.git("diff-tree", "--raw", "--no-abbrev", "-z", self.base, head).encode()
        self.assertTrue(safe_diff(record))
        for end in range(1, len(record)):
            with self.subTest(end=end):
                self.assertFalse(safe_diff(record + record[:end]))
        for invalid in (
            record.replace(b" M\0", b" U\0"), record.replace(b" M\0", b" A\0"),
            record.replace(self.blob.encode(), b"0" * 40), record.replace(b"README.md", b""),
            record.replace(b"README.md", b"docs/../README.md"), record + b"unexpected\0",
        ):
            self.assertFalse(safe_diff(invalid), invalid)

    def test_no_changed_file_limit_or_external_diff(self):
        files = {f"docs/file-{i}.md": self.blob for i in range(3100)}
        head = self.commit(files, self.base)
        self.assert_scope("non-android", self.base, head, GIT_EXTERNAL_DIFF="touch injected")
        self.assertFalse((self.repo / "injected").exists())
        head = self.commit({**files, "version.properties": self.changed}, self.base)
        self.assert_scope("full", self.base, head)


if __name__ == "__main__":
    unittest.main()
