"""Manifest-rooted production source reachability. See docs/ux-feature-placement-guide.md.

Edges require a reference in code, not just a declared import. Resolve source files,
not whole directories: an unused file in a live package cannot act as a bridge.
This is a conservative source tripwire, not a substitute for device journey tests.
"""
import collections
import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

MAIN = Path(__file__).resolve().parents[2] / "app/src/main"
NAMESPACE = "dev.junta.firmamobile"
DEV_ONLY_PACKAGES = {"l10nparity", "scaleaudit"}
ANDROID = "{http://schemas.android.com/apk/res/android}"
DECLARATION = re.compile(
    r"^(?:(?:public|internal|data|enum|sealed|open|abstract|value|inline|actual|expect|"
    r"suspend|const|annotation|fun|infix|operator|tailrec|lateinit|external)\s+)*?"
    r"(?:(?:class|object|interface|typealias)\s+(\w+)|"
    r"(?:val|var|fun)\s+(?:<[^\n]+?>\s+)?(?:[\w.<>?]+\.)?(\w+))", re.M,
)
PATH = re.compile(r"^(?:package|import)\s+([.\w*]+)(?:\s+as\s+(\w+))?;?[ \t]*$", re.M)
WORD = re.compile(r"\b[a-zA-Z_]\w*\b")
QUALIFIED = re.compile(r"\b" + re.escape(NAMESPACE) + r"(?:\.\w+)+")
NON_CODE = re.compile(r'//[^\n]*|/\*.*?\*/|""".*?"""|"(?:[^"\\]|\\.)*"|\'(?:[^\'\\]|\\.)*\'', re.S)


def without_text(match):
    token = match[0]
    if not token.startswith('"'):
        return " "
    # Keep references inside interpolations, but not words in the surrounding literal.
    return " " + " ".join(re.findall(r"\$\{([^{}]*)}", token) + re.findall(r"\$(\w+)", token)) + " "


def entry_points(manifest):
    app = manifest.find("application")
    roots = set()
    for node in [app, *app]:
        if node.tag not in {"application", "activity", "activity-alias", "provider", "receiver", "service"}:
            continue
        name = node.get(ANDROID + ("targetActivity" if node.tag == "activity-alias" else "name"))
        if name:
            roots.add(NAMESPACE + name if name.startswith(".") else name)
    return roots


def index(sources):
    units = {}
    symbols = collections.defaultdict(set)
    packages = collections.defaultdict(dict)
    for path, raw in sources.items():
        code = NON_CODE.sub(without_text, raw)
        headers = PATH.findall(code)
        if not headers or not re.search(r"^package\s", code, re.M):
            raise ValueError(f"No package in {path}")
        package = headers[0][0]
        body = PATH.sub("", code)
        declarations = {a or b for a, b in DECLARATION.findall(body)}
        # A Java source can have a public class with modifiers in any order.
        if str(path).endswith(".java"):
            declarations.add(Path(path).stem)
        for name in declarations:
            key = package + "." + name
            symbols[key].add(path)
            packages[package][name] = symbols[key]
        units[path] = package, headers[1:], body
    return units, symbols, packages


def resolve(key, symbols):
    while key.startswith(NAMESPACE + "."):
        if key in symbols:
            return symbols[key]
        key = key.rpartition(".")[0]
    return ()


def dependencies(unit, symbols, packages):
    package, imports, body = unit
    used = set(WORD.findall(body))
    visible = {package}
    for key, alias in imports:
        if key.endswith(".*"):
            visible.add(key[:-2])
        elif (alias or key.split(".")[-1]) in used:
            yield from resolve(key, symbols)
    for key in QUALIFIED.findall(body):
        yield from resolve(key, symbols)
    for scope in visible:
        table = packages.get(scope, {})
        for name in used.intersection(table):
            yield from table[name]


def missing_packages(sources, manifest):
    units, symbols, packages = index(sources)
    visited = set()
    pending = []
    for root in entry_points(manifest):
        if root.startswith(NAMESPACE + ".") and root not in symbols:
            raise ValueError(f"Manifest class not found: {root}")
        pending.extend(symbols.get(root, ()))
    while pending:
        source = pending.pop()
        if source in visited:
            continue
        visited.add(source)
        pending.extend(dependencies(units[source], symbols, packages))
    reached = {units[path][0] for path in visited}
    return {row[0].removeprefix(NAMESPACE + ".") for row in units.values() if row[0] not in reached}


def production_gaps():
    sources = {p: p.read_text(encoding="utf-8") for p in (MAIN / "java").rglob("*")
               if p.suffix in {".kt", ".java"}}
    return missing_packages(sources, ET.parse(MAIN / "AndroidManifest.xml").getroot())


class PackageReachabilityPolicy(unittest.TestCase):
    def test_no_unreachable_production_packages(self):
        self.assertEqual(set(), production_gaps() - DEV_ONLY_PACKAGES,
                         "Connect an actual route from an Android entry point; see ux-feature-placement-guide.md")

    @staticmethod
    def gaps(main, imports=""):
        manifest = ET.fromstring(f'<manifest xmlns:android="{ANDROID[1:-1]}">'
                                 '<application android:name=".App"/></manifest>')
        sources = {
            "App.kt": f"package {NAMESPACE}\n{imports}\nclass App {{ fun go() = {main} }}",
            "Bridge.kt": f"package {NAMESPACE}\ninternal fun begin() = {NAMESPACE}.tools.Tool()",
            "Tool.kt": f"package {NAMESPACE}.tools\ninternal class Tool",
        }
        return missing_packages(sources, manifest)

    def test_dead_sibling_unused_imports_comments_and_strings_are_not_routes(self):
        for expression in ['"Tool()"', '"""Tool()"""', "Unit // Tool()", "Unit /* Tool() */"]:
            with self.subTest(expression=expression):
                self.assertEqual({"tools"}, self.gaps(expression, f"import {NAMESPACE}.tools.Tool"))

    def test_same_package_bridge_qualified_name_alias_and_star(self):
        self.assertFalse(self.gaps("begin()"))
        for query, name in [("Tool", "Tool"), ("Tool as Choice", "Choice"), ("*", "Tool")]:
            with self.subTest(query=query):
                self.assertFalse(self.gaps(name + "()", f"import {NAMESPACE}.tools.{query}"))

    def test_disconnected_cycles_fail_at_any_depth(self):
        manifest = ET.fromstring(f'<manifest xmlns:android="{ANDROID[1:-1]}">'
                                 '<application><activity android:name=".App"/></application></manifest>')
        for length in range(2, 8):
            with self.subTest(length=length):
                sources = {i: f"package {NAMESPACE}.n{i}\nobject C{i} {{ val p = "
                              f"{NAMESPACE}.n{(i + 1) % length}.C{(i + 1) % length} }}" for i in range(length)}
                sources["app"] = f"package {NAMESPACE}\nclass App"
                self.assertEqual({f"n{i}" for i in range(length)}, missing_packages(sources, manifest))
                sources["app"] += f" {{ val entry = {NAMESPACE}.n0.C0 }}"
                self.assertFalse(missing_packages(sources, manifest))
