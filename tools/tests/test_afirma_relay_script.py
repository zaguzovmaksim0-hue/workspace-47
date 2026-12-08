"""Execute afirma_relay.js structural form-body parser and relay invariants under Node.js."""
import pathlib
import shutil
import subprocess
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "app/src/main/res/raw/afirma_relay.js"

NODE_TEST = r"""
const assert = require("node:assert/strict");
const fs = require("node:fs");
const vm = require("node:vm");

const source = fs.readFileSync(process.argv[1], "utf8");

function createEnv() {
    const posted = [];
    class FakeXHR {
        constructor() {
            this._listeners = {};
            this.readyState = 0;
            this.status = 0;
            this.responseText = "";
        }
        addEventListener(type, fn) {
            (this._listeners[type] = this._listeners[type] || []).push(fn);
        }
        open() {}
        send() {
            this.readyState = 4;
            this.status = 0;
            (this._listeners.readystatechange || []).forEach(fn => fn.call(this, { stopImmediatePropagation() {} }));
        }
        abort() {}
        dispatchEvent() {}
    }
    const win = {
        location: { protocol: "https:", href: "https://www.sevilla.org/ovweb/ov-web-certificado/index.xhtml" },
        FirmaMobileAfirmaRelay: { postMessage(msg) { posted.push(JSON.parse(msg)); } },
        FirmaMobileFrameDocumentId: "0123456789abcdef0123456789abcdef",
        XMLHttpRequest: FakeXHR,
        URL,
        Event: class { constructor(t) { this.type = t; } },
        setTimeout() { return 1; },
        clearTimeout() {},
    };
    win.window = win;
    win.top = win;
    vm.runInNewContext(source, win);
    return { win, posted };
}

const { win, posted } = createEnv();
function sendXhr(method, url, body) {
    const before = posted.length;
    const xhr = new win.XMLHttpRequest();
    xhr.open(method, url, true);
    xhr.send(body);
    if (posted.length > before) {
        const msg = posted[before];
        win.FirmaMobileAfirmaRelay.onmessage({ data: JSON.stringify({ v: 1, rid: msg.rid, status: "ok" }) });
        return msg;
    }
    return null;
}

const id64 = "A".repeat(64);
const id65 = "B".repeat(65);
const id128 = "C".repeat(128);
const id129 = "D".repeat(129);
const servlet = "https://www.sevilla.org/ovweb/sign/RetrieveService";

// Valid GET check and POST get/put variants (including reordered keys, 128-char ID, optional it).
assert.equal(sendXhr("GET", "https://www.sevilla.org/ovweb/sign/StorageService?op=check", "")?.op, "check");
assert.equal(sendXhr("POST", servlet, `op=get&v=1_0&id=${id64}&it=0`)?.id, id64);
assert.equal(sendXhr("POST", servlet, `it=7&id=${id65}&v=1_0&op=get`)?.id, id65);
assert.equal(sendXhr("POST", servlet, `v=1_0&id=${id128}&op=get`)?.id, id128);
const put = sendXhr("POST", "https://www.sevilla.org/ovweb/sign/StorageService", `dat=abc%2B123&id=${id128}&v=1_0&op=put`);
assert.equal(put?.op, "put");
assert.equal(put?.id, id128);
assert.equal(put?.dat, "abc%2B123");

// Invalid / malformed / oversized / duplicate / extra keys / insecure scheme must be rejected.
for (const [m, u, b] of [
    ["POST", servlet, `op=get&v=1_0&id=${id129}&it=1`],
    ["POST", servlet, "op=get&v=1_0&id=abc&id=def&it=1"],
    ["POST", servlet, "op=get&v=1_0&id=abc&it=1&extra=1"],
    ["POST", servlet, "op=get&v=1_0&id=abc&it=notdigits"],
    ["POST", servlet, "op=get&v=2_0&id=abc&it=1"],
    ["POST", servlet, "op=get&v=1_0&id=bad%20id&it=1"],
    ["POST", servlet, "op=get&v=1_0&id=%E0%A4%A&it=1"],
    ["POST", servlet, "op=put&v=1_0&id=abc"],
    ["POST", "http://www.sevilla.org/ovweb/sign/RetrieveService", "op=get&v=1_0&id=abc&it=1"],
    ["GET", "https://www.sevilla.org/ovweb/sign/CheckTimeService", ""],
]) {
    assert.equal(sendXhr(m, u, b), null, `Expected rejection for ${m} ${u} ${b}`);
}

// Seeded permutation test across valid op=get and op=put field orders.
let seed = 0xA2062026;
const nextInt = n => {
    seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0;
    return seed % n;
};
for (let i = 0; i < 64; i++) {
    const idLen = 1 + nextInt(128);
    const id = "s" + String(i) + "_".repeat(Math.max(0, idLen - String(i).length - 1));
    const isPut = (i % 2) === 1;
    const pairs = isPut
        ? [`op=put`, `v=1_0`, `id=${id}`, `dat=payload_${i}`]
        : (i % 4 === 0 ? [`op=get`, `v=1_0`, `id=${id}`] : [`op=get`, `v=1_0`, `id=${id}`, `it=${nextInt(50)}`]);
    for (let j = pairs.length - 1; j > 0; j--) {
        const k = nextInt(j + 1);
        [pairs[j], pairs[k]] = [pairs[k], pairs[j]];
    }
    const msg = sendXhr("POST", servlet, pairs.join("&"));
    assert.ok(msg, `Permutation ${i} must match`);
    assert.equal(msg.op, isPut ? "put" : "get");
    assert.equal(msg.id, id);
    if (isPut) assert.equal(msg.dat, `payload_${i}`);
}
process.stdout.write("relay script scenarios passed\n");
"""


class AfirmaRelayScriptTest(unittest.TestCase):
    @unittest.skipUnless(shutil.which("node"), "Node.js is required to execute the JavaScript relay")
    def test_structural_form_parser_and_seeded_permutations(self):
        result = subprocess.run(
            ["node", "-e", NODE_TEST, str(SCRIPT)],
            capture_output=True, text=True, timeout=30,
        )
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)


if __name__ == "__main__":
    unittest.main()
