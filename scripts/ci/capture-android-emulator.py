#!/usr/bin/env python3
"""Preserve the hosted emulator launcher's streams and QEMU wait status."""
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import shutil
import signal
import subprocess
import sys


def now():
    return datetime.now(timezone.utc).isoformat()


def main():
    if any(os.getenv(key) != value for key, value in {
        "CI": "true", "GITHUB_ACTIONS": "true", "RUNNER_OS": "Linux",
        "RUNNER_ENVIRONMENT": "github-hosted",
    }.items()):
        sys.exit("Android emulator capture is only for hosted Linux CI.")

    launcher = Path(os.environ["ANDROID_HOME"]) / "emulator/emulator"
    original = launcher.with_name("emulator.jfm-original")
    output = Path(os.environ["RUNNER_TEMP"]) / "jfm-qemu"
    if sys.argv[1:] == ["install"]:
        # A failed recorder installation must leave the SDK and its retry slot intact.
        if (os.path.lexists(original) or not launcher.is_file() or launcher.is_symlink()
                or not os.access(launcher, os.X_OK)):
            sys.exit("Expected a fresh executable Android emulator launcher.")
        output.mkdir(mode=0o700, exist_ok=False)
        moved = False
        try:
            for name, path in {
                "emulator-properties.txt": launcher.with_name("source.properties"),
                "image-properties.txt": launcher.parent.parent /
                    "system-images/android-36/google_apis/x86_64/source.properties",
            }.items():
                if path.is_file():
                    shutil.copyfile(path, output / name)
            # Keep the original in its SDK directory, with all relative libraries.
            launcher.rename(original)
            moved = True
            shutil.copyfile(__file__, launcher)
            launcher.chmod(0o755)
        except BaseException:
            if moved:
                original.replace(launcher)
            shutil.rmtree(output)  # Only the directory this invocation created exclusively.
            raise
        return 0

    args = sys.argv[1:]
    if "-port" not in args or "-avd" not in args:
        os.execv(original, [str(launcher), *args])

    # The runner starts this command in the background. Close its inherited
    # pipes so neither the recorder nor QEMU holds the action step open.
    with (output / "stdout.log").open("wb") as stdout, (output / "stderr.log").open("wb") as stderr:
        os.dup2(stdout.fileno(), 1)
        os.dup2(stderr.fileno(), 2)
        child = subprocess.Popen([str(launcher), *args], executable=original, stdin=subprocess.DEVNULL)
        def forward_signal(signum, _frame):
            try:
                child.send_signal(signum)
            except ProcessLookupError:
                pass
        for sig in (signal.SIGTERM, signal.SIGINT):
            signal.signal(sig, forward_signal)
        start = output / "start.pending"
        start.write_text(json.dumps({
            "pid": child.pid, "started_at": now(), "args": args,
        }) + "\n", encoding="utf-8")

        start.replace(output / "start.json")

        # The Android launcher execs QEMU in the same process on Linux.
        # Wait without reaping first so /proc still identifies the zombie.
        while True:
            try:
                os.waitid(os.P_PID, child.pid, os.WEXITED | os.WNOWAIT)
                break
            except InterruptedError:
                continue
        exited_at = now()
        try:
            command = Path(f"/proc/{child.pid}/comm").read_text(encoding="utf-8").strip()
        except OSError:
            command = None
        status = child.wait()
        pending = output / "exit.pending"
        pending.write_text(json.dumps({
            "pid": child.pid,
            "exited_at": exited_at,
            "phase": "qemu-system" if (command or "").startswith("qemu-system-") else "unverified",
            "comm": command,
            "exit_code": status if status >= 0 else None,
            "signal": -status if status < 0 else None,
            "signal_name": signal.strsignal(-status) if status < 0 else None,
        }) + "\n", encoding="utf-8")
        pending.replace(output / "exit.json")
        return status if status >= 0 else 128 - status


if __name__ == "__main__":
    sys.exit(main())
