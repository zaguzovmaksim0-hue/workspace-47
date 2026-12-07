"""Static invariants for the shipped AutoFirma shim; no shim is executed here."""
import json
from pathlib import Path
import random
import re
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools"))
import generate_afirma_shim as generator

SOURCE = ROOT / "config/afirma_shim"
SEED = 0xAF1726
# Simple source-level tripwires, not a general-purpose JavaScript sandbox.
GAP = r"(?:\s|/\*[\s\S]*?\*/|//[^\r\n]*(?:\r?\n|$))*"
PRIMITIVES = re.compile(
    rf"\beval{GAP}\(|\bnew\b{GAP}\bFunction\b|"
    rf"\bdocument{GAP}(?:\??\.{GAP}write\b|\[{GAP}(['\"])write\1{GAP}\])"
)
INSECURE = re.compile(r"http://", re.IGNORECASE)
# These two W3C identifiers name digest algorithms; they are not fetch targets.
W3C = {
    "34-canarias.js": (
        r'(?m)^ *"referencesDigestMethod=http://www\.w3\.org/2001/04/xmlenc#sha512\\n" \+$',
        "canariasExtraProperties", 2, "args[3] === canariasExtraProperties",
    ),
    "35-xunta.js": (
        r'(?m)^ *referencesDigestMethod: "http://www\.w3\.org/2000/09/xmldsig#sha1",$',
        "xuntaFixedProperties", 3, "Object.entries(xuntaFixedProperties)",
    ),
}
# ISCIII supplies a legacy marker identifying its selectCertificate invocation.
# Keep the entire tiny matcher shape pinned, not an exemption for this host:
# the marker may only be compared with the caller's first argument.
ISCIII = re.compile(
    r'\s*matchesIsciiiSelection = a => \{\s*'
    r'const iPage = "https://sede\.isciii\.gob\.es/cargaApplet\.jsp\?accion=generico&recurso\.opcion=null";\s*'
    r'const iProps = "serverUrl=http://dtomcat7\.isciiides\.es:8080/'
    r'afirma-server-triphase-signer/SignatureService";\s*'
    r'return iSel && location\.href === iPage && a\.length === 3 && a\[0\] === iProps &&\s*'
    r'typeof a\[1\] === "function" && typeof a\[2\] === "function";\s*};\s*'
)


def validate_source(name, source):
    hit = PRIMITIVES.search(source)
    if hit:
        raise ValueError(f"{name}: dynamic execution or document.write")
    hits = list(INSECURE.finditer(source))
    if not hits:
        return
    if len(hits) == 1 and name == "40-isciii-selection.js" and ISCIII.fullmatch(source):
        return
    if len(hits) == 1 and name in W3C:
        line, variable, count, consumer = W3C[name]
        marker = re.search(line, source)
        if (marker and marker.start() <= hits[0].start() < marker.end()
                and len(re.findall(rf"\b{variable}\b", source)) == count and consumer in source):
            return
    raise ValueError(f"{name}: unreviewed raw http:// literal or changed use of a reviewed marker")


def manifest_order(directory):
    manifest = json.loads((directory / "manifest.json").read_text(encoding="utf-8"))
    names = manifest["parts"]
    found = {f.name for f in directory.glob("*.js")}
    if not names or len(set(names)) != len(names) or set(names) != found:
        raise ValueError("manifest must list each on-disk fragment exactly once")
    return names


def syntax_check(parts, selections):
    # A few sections intentionally open/close a shared IIFE. Compile complete
    # scripts (including optional portal combinations) with V8, never run them.
    node = shutil.which("node")
    if not node:
        raise RuntimeError("Node.js is required to parse the assembled AutoFirma shim")
    parser = (
        "const {Script} = require('node:vm');"
        "const [parts, cases] = JSON.parse(require('node:fs').readFileSync(0,'utf8'));"
        "for(const [i, indices] of cases.entries()) "
        "new Script(indices.map(j=>parts[j]).join(''),{filename:'afirma-variant-'+i+'.js'});"
    )
    return subprocess.run([node, "-e", parser], input=json.dumps([parts, selections]),
                          text=True, capture_output=True, timeout=30, check=False)


class AfirmaShimFragmentsIntegrity(unittest.TestCase):
    def test_inventory_order_and_bytes_match_packaged_resources(self):
        names = manifest_order(SOURCE)
        parts = [(SOURCE / name).read_bytes() for name in names]
        ranges = generator.RESOURCE_RANGES
        self.assertEqual(list(range(len(names))), [i for _, a, b in ranges for i in range(a, b)])
        self.assertEqual(b"".join(parts), generator.compose(ROOT))
        self.assertFalse(generator.synchronize(ROOT))  # read-only
        for resource, start, end in ranges:
            with self.subTest(resource=resource):
                self.assertEqual((ROOT / generator.RAW / resource).read_bytes(), b"".join(parts[start:end]))

    def test_every_fragment_is_free_of_unreviewed_primitives_and_http(self):
        for name in manifest_order(SOURCE):
            with self.subTest(fragment=name):
                validate_source(name, (SOURCE / name).read_text(encoding="utf-8"))

    def test_regeneration_is_idempotent_independent_of_directory_creation_order(self):
        names = manifest_order(SOURCE)
        random.Random(SEED).shuffle(names)
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            directory = root / "config/afirma_shim"
            directory.mkdir(parents=True)
            for name in [*names, "manifest.json"]:
                shutil.copyfile(SOURCE / name, directory / name)
            self.assertTrue(generator.synchronize(root, write=True))
            self.assertFalse(generator.synchronize(root, write=True))
            self.assertFalse(generator.synchronize(root))
            for resource, _, _ in generator.RESOURCE_RANGES:
                self.assertEqual((ROOT / generator.RAW / resource).read_bytes(),
                                 (root / generator.RAW / resource).read_bytes())

    def test_v8_parses_full_core_single_portal_and_seeded_combinations(self):
        resources = [name for name, _, _ in generator.RESOURCE_RANGES]
        core = {f"afirma_shim_{key}.js" for key in ("bootstrap", "request_ids", "handlers",
                                                     "batch_results", "installation")}
        self.assertTrue(core <= set(resources))
        all_ids = list(range(len(resources)))
        required = {i for i in all_ids if resources[i] in core}
        optional = sorted(set(all_ids) - required)
        rng = random.Random(SEED)
        cases = [all_ids, sorted(required), *(sorted(required | {i}) for i in optional)]
        for _ in range(12):
            cases.append(sorted(required | {i for i in optional if rng.getrandbits(1)}))
        parts = [(ROOT / generator.RAW / name).read_text(encoding="utf-8") for name in resources]
        result = syntax_check(parts, cases)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertNotEqual(0, syntax_check(["(() => {"], [[0]]).returncode)

    def test_seeded_mutations_are_not_exempted_by_filename_or_known_url(self):
        rng = random.Random(SEED)
        names = manifest_order(SOURCE)
        for text in ("eval (", "new /* gap */ Function", 'document["write"]', "document . write",
                     '"http://example.invalid"', '"http://www.w3.org/2001/04/xmlenc#sha512"'):
            name = rng.choice(names)
            with self.subTest(name=name, text=text), self.assertRaises(ValueError):
                validate_source(name, (SOURCE / name).read_text(encoding="utf-8") + text)
        for name, (_, variable, _, _) in W3C.items():
            source = (SOURCE / name).read_text(encoding="utf-8")
            with self.subTest(reference=name), self.assertRaises(ValueError):
                validate_source(name, source + f"\nconst extraUse = {variable};\n")
        name = "40-isciii-selection.js"
        legacy = (SOURCE / name).read_text(encoding="utf-8")
        with self.assertRaises(ValueError):
            validate_source(name, legacy.replace("a[0] === iProps", "a[0] !== iProps"))

    def test_duplicate_missing_and_extra_manifest_members_are_rejected(self):
        rng = random.Random(SEED)
        for entries in (["00-a.js", "00-a.js"], [], ["00-b.js"], ["00-a.js", "00-b.js"]):
            with self.subTest(entries=entries), tempfile.TemporaryDirectory() as tmp:
                folder = Path(tmp)
                (folder / "00-a.js").write_text(f"// {rng.randrange(100)}\n", encoding="utf-8")
                (folder / "manifest.json").write_text(json.dumps({"format": 1, "parts": entries}), encoding="utf-8")
                with self.assertRaises(ValueError):
                    manifest_order(folder)


if __name__ == "__main__":
    unittest.main()
