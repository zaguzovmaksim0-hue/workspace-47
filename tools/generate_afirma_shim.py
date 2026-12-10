#!/usr/bin/env python3
"""Compose the packaged shim from ordered source sections, without rewriting JS."""
import argparse
import json
import os
from pathlib import Path
import re
import stat
import tempfile

MAX_SCRIPT_CHARS = 96 * 1024
MAX_SOURCE_BYTES = MAX_SCRIPT_CHARS * 4
MAX_PARTS = 64
NAME = re.compile(r"[0-9]{2}-[a-z0-9-]+\.js\Z")
RAW = Path("app/src/main/res/raw")
# Fixed source ranges; Kotlin selects the optional portal resources.
RESOURCE_RANGES = (
    ("afirma_shim_bootstrap.js", 0, 3),
    ("afirma_shim_cantabria.js", 3, 4),
    ("afirma_shim_jccm.js", 4, 5),
    ("afirma_shim_jccm_registro.js", 5, 6),
    ("afirma_shim_airef.js", 6, 7),
    ("afirma_shim_cdti.js", 7, 8),
    ("afirma_shim_policia.js", 8, 9),
    ("afirma_shim_gran_canaria.js", 9, 10),
    ("afirma_shim_fuerteventura.js", 10, 11),
    ("afirma_shim_mineco.js", 11, 12),
    ("afirma_shim_canarias.js", 12, 13),
    ("afirma_shim_aemet.js", 13, 14),
    ("afirma_shim_xunta.js", 14, 15),
    ("afirma_shim_acceda.js", 15, 16),
    ("afirma_shim_sevilla_atse.js", 16, 17),
    ("afirma_shim_ugr.js", 17, 18),
    ("afirma_shim_badajoz.js", 18, 19),
    ("afirma_shim_isciii_selection.js", 19, 20),
    ("afirma_shim_valencia_selection.js", 20, 21),
    ("afirma_shim_request_ids.js", 21, 22),
    ("afirma_shim_euskadi_post.js", 22, 23),
    ("afirma_shim_handlers.js", 23, 25),
    ("afirma_shim_melilla_batch.js", 25, 26),
    ("afirma_shim_lugo_batch.js", 26, 27),
    ("afirma_shim_caib_batch.js", 27, 28),
    ("afirma_shim_batch_results.js", 28, 29),
    ("afirma_shim_installation.js", 29, 32),
)
# Names, not just counts: a valid permutation must never change which code is
# shipped to a given portal. compose() can still compose an arbitrary manifest.
PACKAGED_ORDER = (
    "00-bootstrap.js", "10-diagnostics.js", "20-contracts.js",
    "25-cantabria.js", "26-jccm.js", "27-jccm-registro.js",
    "28-airef.js", "29-cdti.js", "30-policia.js",
    "31-gran-canaria.js", "32-fuerteventura.js", "33-mineco.js",
    "34-canarias.js", "35-aemet.js", "35-xunta.js",
    "36-acceda.js", "37-sevilla-atse.js", "38-ugr.js",
    "39-badajoz.js", "40-isciii-selection.js", "41-valencia-selection.js",
    "30-request-ids.js", "30-euskadi-post.js", "40-request-lifecycle.js",
    "50-single-sign.js", "60-melilla-batch.js", "61-lugo-batch.js",
    "70-caib-batch.js", "80-setup-and-results.js", "90-observation-and-wrappers.js",
    "95-installation.js", "99-native-uri.js",
)


def _object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError("duplicate manifest key")
        result[key] = value
    return result


def _regular(path):
    if path.is_symlink() or not path.is_file():
        raise ValueError("expected a regular non-symlink source file")


def _directory(root, relative):
    root = Path(root).resolve()
    directory = root / relative
    if directory.resolve() != directory:
        raise ValueError("linked shim directory")
    return directory


def _read_parts(root, *, packaged=False):
    directory = _directory(root, "config/afirma_shim")
    if directory.is_symlink() or not directory.is_dir():
        raise ValueError("missing or linked source directory")
    manifest = directory / "manifest.json"
    _regular(manifest)
    if manifest.stat().st_size > 8192:
        raise ValueError("manifest is too large")
    with manifest.open("rb") as stream:
        manifest_bytes = stream.read(8193)
    if len(manifest_bytes) > 8192:
        raise ValueError("manifest is too large")
    try:
        specification = json.loads(manifest_bytes.decode("utf-8"), object_pairs_hook=_object)
    except (UnicodeDecodeError, json.JSONDecodeError, RecursionError) as error:
        raise ValueError("invalid manifest JSON") from error
    if not isinstance(specification, dict) or set(specification) != {"format", "parts"}:
        raise ValueError("invalid manifest shape")
    if type(specification["format"]) is not int or specification["format"] != 1:
        raise ValueError("unsupported manifest format")
    names = specification["parts"]
    if not isinstance(names, list) or not 1 <= len(names) <= MAX_PARTS:
        raise ValueError("invalid source count")
    if any(not isinstance(name, str) or NAME.fullmatch(name) is None for name in names):
        raise ValueError("invalid source name")
    if len(set(names)) != len(names):
        raise ValueError("duplicate source name")
    if packaged and tuple(names) != PACKAGED_ORDER:
        raise ValueError("manifest differs from Android module order")
    if {p.name for p in directory.glob("*.js")} != set(names):
        raise ValueError("missing or unlisted JavaScript source")
    parts = []
    total_bytes = 0
    for name in names:
        path = directory / name
        _regular(path)
        size = path.stat().st_size
        if size == 0 or size > MAX_SOURCE_BYTES - total_bytes:
            raise ValueError("source size outside bounds")
        with path.open("rb") as stream:
            data = stream.read(size + 1)
        if len(data) != size:
            raise ValueError("source changed while reading")
        try:
            text = data.decode("utf-8")
        except UnicodeDecodeError as error:
            raise ValueError("source must be UTF-8") from error
        if "\r" in text or not text.endswith("\n"):
            raise ValueError("source must use LF with a final newline")
        if not text.strip() or "\0" in text:
            raise ValueError("empty or corrupted JavaScript fragment")
        total_bytes += len(data)
        parts.append(data)
    combined = b"".join(parts)
    if len(combined.decode("utf-8").encode("utf-16-le")) // 2 > MAX_SCRIPT_CHARS:
        raise ValueError("script exceeds runtime character bound")
    return parts


def compose(root):
    return b"".join(_read_parts(root))


def synchronize(root, *, write=False):
    parts = _read_parts(root, packaged=True)
    raw = _directory(root, RAW)
    expected = {name for name, _, _ in RESOURCE_RANGES}
    if {p.name for p in raw.glob("afirma_shim*.js")} - expected:
        raise ValueError("unlisted packaged shim fragment")
    # A bad later slot must not leave the earlier packaged modules half updated.
    pending = []
    for name, start, end in RESOURCE_RANGES:
        output = raw / name
        combined = b"".join(parts[start:end])
        if output.is_symlink():
            raise ValueError("output must not be a symlink")
        if output.exists():
            _regular(output)
            if output.stat().st_size == len(combined):
                with output.open("rb") as stream:
                    if stream.read(len(combined) + 1) == combined:
                        continue
        pending.append((output, combined))
    if pending and not write:
        raise ValueError("packaged shim is stale; run tools/generate_afirma_shim.py --write")
    for output, combined in pending:
        _replace_output(output, combined)
    return bool(pending)


def _replace_output(output, combined):
    mode = stat.S_IMODE(output.stat().st_mode) if output.exists() else 0o644
    output.parent.mkdir(parents=True, exist_ok=True)
    descriptor, name = tempfile.mkstemp(prefix=".afirma-shim-", dir=output.parent)
    temporary = Path(name)
    try:
        with os.fdopen(descriptor, "wb") as stream:
            stream.write(combined)
            stream.flush()
            os.fsync(stream.fileno())
        temporary.chmod(mode)
        if output.is_symlink():
            raise ValueError("output became a symlink")
        os.replace(temporary, output)
    finally:
        temporary.unlink(missing_ok=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    flags = parser.add_mutually_exclusive_group()
    flags.add_argument("--check", action="store_true", help="check only (default)")
    flags.add_argument("--write", action="store_true", help="regenerate the tracked resource")
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[1]
    try:
        changed = synchronize(root, write=args.write)
    except (ValueError, OSError) as error:
        parser.exit(1, f"Shim composition failed: {error}\n")
    print("Shim resource updated" if changed else "Shim resource is up to date")


if __name__ == "__main__":
    main()
