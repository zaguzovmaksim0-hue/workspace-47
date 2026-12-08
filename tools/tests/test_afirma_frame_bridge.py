"""Execute the document-start hook against a small DOM, without a live website."""
import pathlib
import shutil
import subprocess
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "app/src/main/res/raw/afirma_frame.js"

NODE_TEST = r"""
const assert = require("node:assert/strict");
const fs = require("node:fs");
const vm = require("node:vm");
const source = fs.readFileSync(process.argv[1], "utf8");
function environment(options = {}) {
    const document = {};
    const messages = [];
    let observeCallback, observed, connected = false;
    const frames = [], listeners = {}, timers = new Map();
    let nextTimer = 0;
    function flush() {
        let turns = 0;
        while ([...timers.values()].some(t => t.delay === 0)) {
            assert.ok(++turns < 10000, "scan must yield and terminate");
            const [id, timer] = [...timers.entries()].find(([_, t]) => t.delay === 0);
            timers.delete(id); timer.callback();
        }
    }
    class Frame {
        constructor(owner = document) {
            this.ownerDocument = owner; this.attributes = {}; this.attributeNodes = {};
            this.nodeType = 1; this.isConnected = true; frames.push(this);
        }
        setAttribute(name, value) { this.attributes[String(name).toLowerCase()] = value; }
        getAttribute(name) { return this.attributes[name] ?? null; }
        removeAttribute(name) { delete this.attributes[name]; }
        getAttributeNode(name) { return this.attributeNodes[name] || null; }
        setAttributeNode(attribute) {
            if (attribute.ownerElement && attribute.ownerElement !== this) throw new Error("InUseAttributeError");
            const previous = this.getAttributeNode(attribute.name);
            this.attributeNodes[attribute.name] = attribute;
            this.attributes[attribute.name] = attribute.value;
            attribute.ownerElement = this;
            return previous;
        }
        setAttributeNodeNS(attribute) { return this.setAttributeNode(attribute); }
    }
    Object.defineProperty(Frame.prototype, "src", {
        get() { return this.originalSrc; },
        set(value) { this.originalSrc = value; },
        configurable: true, enumerable: true
    });
    document.createElement = function (name) {
        assert.equal(name, "iframe");
        return new Frame();
    };
    document.createAttribute = function (name) {
        return { name, value: "", namespaceURI: null, ownerElement: null };
    };
    document.getElementsByTagName = name => name === "iframe" ? frames.filter(f => f.ownerDocument === document && f.isConnected) : [];
    document.documentElement = { appendChild(frame) { return frame; } };
    const window = {
        HTMLIFrameElement: Frame,
        MutationObserver: class {
            constructor(callback) { observeCallback = callback; }
            observe(target, options) { connected = true; observed = { target, options }; }
            disconnect() { connected = false; }
        },
        crypto: { getRandomValues(array) { array.fill(23); return array; } },
        setTimeout(callback, delay) { timers.set(++nextTimer, {callback, delay}); return nextTimer; },
        clearTimeout(id) { timers.delete(id); },
        addEventListener(name, callback) { listeners[name] = callback; }
    };
    window.top = options.subframe ? {} : window;
    if (!options.noBridge) {
        window.FirmaMobileFrameAfirma = {
            postMessage(message) {
                if (options.throwOnMessage) throw new Error("unavailable");
                messages.push(message);
            }
        };
    }
    const context = vm.createContext({
        window, document, location: { protocol: options.insecure ? "http:" : "https:" },
        Uint8Array
    });
    vm.runInContext("(" + source + ")(" + (options.limit || 16777216) + ")", context);
    return { window, document, Frame, messages, observed, flush,
        get connected() { return connected; },
        event(name) { if (listeners[name]) listeners[name](); flush(); },
        ack(accepted, index = messages.length - 1) {
            const id = messages[index].split("\n")[1];
            window.FirmaMobileFrameAfirma.onmessage({data: id + (accepted ? ":accepted" : ":rejected")});
            flush();
        },
        mutate(records) { if (observeCallback && connected) observeCallback(records); flush(); } };
}
const request = "afirma://sign?dat=YWJj";
{
    const e = environment(), frame = new e.Frame();
    frame.src = request;
    assert.equal(frame.originalSrc, undefined);
    assert.equal(e.messages.length, 1);
    assert.equal(e.messages[0], e.window.FirmaMobileFrameDocumentId + "\n00000001\n" + request);
    assert.match(e.window.FirmaMobileFrameDocumentId, /^[0-9a-f]{32}$/);
    assert.equal(Object.getOwnPropertyDescriptor(e.window, "FirmaMobileFrameDocumentId").writable, false);
    assert.equal(Object.getOwnPropertyDescriptor(e.window, "FirmaMobileFrameDocumentId").configurable, false);
}
{
    const e = environment(), frame = new e.Frame();
    frame.setAttribute("SRC", request);
    assert.equal(e.messages.length, 1);
    assert.equal(frame.attributes.src, undefined);
    frame.setAttribute("title", "ordinary title");
    assert.equal(frame.attributes.title, "ordinary title");
}
{
    const e = environment(), frame = new e.Frame();
    const url = "https://portal.example/?atributo=one&atributo=two";
    frame.src = url;
    frame.setAttribute("src", url);
    assert.equal(frame.originalSrc, url);
    assert.equal(frame.attributes.src, url);
    assert.deepEqual(e.messages, []);
}
{
    const e = environment(), foreignDocumentFrame = new e.Frame({});
    foreignDocumentFrame.src = request;
    assert.equal(foreignDocumentFrame.originalSrc, request);
    assert.deepEqual(e.messages, []);
}
for (const options of [{subframe:true}, {insecure:true}, {noBridge:true}]) {
    const e = environment(options), frame = new e.Frame();
    frame.src = request;
    assert.equal(frame.originalSrc, request);
    assert.deepEqual(e.messages, []);
    assert.equal(e.window.FirmaMobileFrameDocumentId, undefined);
}
{
    const e = environment({limit:16}), frame = new e.Frame();
    frame.src = request;
    assert.equal(frame.originalSrc, request);
    assert.deepEqual(e.messages, []);
}
{
    const e = environment({throwOnMessage:true}), frame = new e.Frame();
    frame.src = request;
    assert.equal(frame.originalSrc, request);
}
// Pinned official AutoScript creates a detached iframe and sets an Attr node.
{
    const e = environment();
    const iframeElem = e.document.createElement("iframe");
    const srcAttr = e.document.createAttribute("src");
    srcAttr.value = request;
    assert.equal(iframeElem.setAttributeNode(srcAttr), null);
    e.document.documentElement.appendChild(iframeElem);
    assert.equal(e.messages.length, 1);
    assert.equal(iframeElem.attributes.src, undefined);
}
{
    const e = environment(), frame = new e.Frame();
    const attribute = e.document.createAttribute("src");
    attribute.value = request;
    assert.equal(frame.setAttributeNodeNS(attribute), null);
    assert.equal(e.messages.length, 1);
    assert.equal(frame.attributes.src, undefined);
}
{
    const e = environment(), frame = new e.Frame({});
    const attribute = e.document.createAttribute("src");
    attribute.value = request;
    frame.setAttributeNode(attribute);
    assert.equal(frame.attributes.src, request);
    assert.deepEqual(e.messages, []);
}
{
    const e = environment(), frame = new e.Frame();
    const attribute = e.document.createAttribute("src");
    attribute.value = "https://portal.example/?atributo=one&atributo=two";
    assert.equal(frame.setAttributeNode(attribute), null);
    const replacement = e.document.createAttribute("src");
    replacement.value = "https://portal.example/next";
    assert.equal(frame.setAttributeNode(replacement), attribute);
    assert.equal(frame.attributes.src, replacement.value);
    assert.deepEqual(e.messages, []);
}
// Parser-created nested markup, equivalent to innerHTML/insertAdjacentHTML.
{
    const e = environment(), frame = new e.Frame();
    frame.attributes.src = request;
    const container = { nodeType: 1, ownerDocument: e.document, firstElementChild: frame };
    frame.parentElement = container;
    assert.equal(e.observed.target, e.document);
    assert.equal(e.observed.options.subtree, true);
    e.mutate([{type:"childList", addedNodes:[container]}]);
    assert.equal(e.messages.length, 1);
    assert.equal(frame.getAttribute("src"), request);
    e.mutate([{type:"attributes", target:frame}, {type:"childList", addedNodes:[container]}]);
    assert.equal(e.messages.length, 1);
}
{
    const e = environment(), frame = new e.Frame();
    frame.attributes.src = request;
    e.mutate([{type:"attributes", target:frame}]);
    assert.equal(e.messages.length, 1);
    assert.equal(frame.getAttribute("src"), request);
}
{
    const e = environment(), foreign = new e.Frame({}), detached = new e.Frame();
    const ordinary = new e.Frame();
    foreign.attributes.src = detached.attributes.src = request;
    detached.isConnected = false;
    ordinary.attributes.src = "https://portal.example/";
    e.mutate([{type:"childList", addedNodes:[foreign, detached, ordinary]}]);
    assert.deepEqual(e.messages, []);
    assert.equal(foreign.getAttribute("src"), request);
    assert.equal(detached.getAttribute("src"), request);
    assert.equal(ordinary.getAttribute("src"), "https://portal.example/");
}
for (const options of [{subframe:true}, {insecure:true}, {noBridge:true},
        {limit:16}, {throwOnMessage:true}]) {
    const e = environment(options), frame = new e.Frame();
    frame.attributes.src = request;
    e.mutate([{type:"childList", addedNodes:[frame]}]);
    assert.deepEqual(e.messages, []);
    assert.equal(frame.getAttribute("src"), request);
}
{
    const e = environment();
    const frames = Array.from({length:3000}, () => new e.Frame());
    frames.forEach(frame => { frame.attributes.src = request; });
    e.mutate([{type:"childList", addedNodes:frames}]);
    assert.equal(e.messages.length, 1);
    e.ack(true);
    assert.equal(frames[2999].getAttribute("src"), request);
}
// A late iframe is visible even after thousands of ordinary DOM nodes.
{
    const e = environment(), frame = new e.Frame();
    frame.attributes.src = request;
    const ordinary = Array.from({length: 3000}, () => ({nodeType: 1, ownerDocument: e.document}));
    const container = {nodeType: 1, ownerDocument: e.document, children: [...ordinary, frame]};
    e.mutate([{type:"childList", addedNodes:[container]}]);
    assert.equal(e.messages.length, 1);
    e.ack(false);
    assert.equal(frame.getAttribute("src"), request);
    e.mutate([{type:"attributes", target:frame}]);
    assert.equal(e.messages.length, 1);
}
// The bridge serializes unique requests, coalesces duplicates and ignores stale replies.
{
    const e = environment(), a = new e.Frame(), b = new e.Frame(), c = new e.Frame();
    a.src = request; b.src = request; c.src = request + "&id=2";
    assert.equal(e.messages.length, 1);
    e.ack(false);
    assert.equal(a.originalSrc, request);
    assert.equal(b.originalSrc, request);
    assert.equal(e.messages.length, 2);
    e.ack(true, 0);
    assert.equal(c.originalSrc, undefined);
    e.ack(false, 1);
    assert.equal(c.originalSrc, request + "&id=2");
}
{
    const e = environment(), a = new e.Frame();
    a.src = request;
    a.src = "https://portal.example/next";
    e.ack(false);
    assert.equal(a.originalSrc, "https://portal.example/next");
}
{
    const e = environment(), frame = new e.Frame();
    assert.equal(e.connected, true);
    e.event("pagehide");
    assert.equal(e.connected, false);
    frame.attributes.src = request;
    e.mutate([{type:"attributes", target:frame}]);
    assert.equal(e.messages.length, 0);
    e.event("pageshow");
    assert.equal(e.connected, true);
    assert.equal(e.messages.length, 1);
    e.event("pagehide"); e.event("pageshow");
    assert.equal(e.messages.length, 1);
}
// The frame hook transports opaque AutoScript requests; interpretation belongs
// to the native layer. Never decode/re-encode properties, data or batch XML here.
{
    const operations = ["sign", "cosign", "countersign", "save", "batch"];
    let seed = 0xAF172608;
    const random = () => (seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0);
    for (let i = 0; i < 80; i++) {
        const op = operations[i % operations.length], e = environment(), frame = new e.Frame();
        const sample = op === "batch"
            ? "<signbatch algorithm=\"SHA256withRSA\"><singlesign Id=\"trámite-" + i + "\"/></signbatch>"
            : "máñana de firma " + i;
        const params = [
            "format=AUTO",
            "dat=" + encodeURIComponent(Buffer.from(sample).toString("base64")),
            "properties=" + encodeURIComponent("modo=á+ ñ/=& número " + random())
        ];
        // Rotate the parameters: their spelling, escaping and order are opaque.
        const n = random() % params.length;
        const uri = "afirma://" + op + "?" + params.slice(n).concat(params.slice(0, n)).join("&");
        const observed = (i % 2) === 0;
        if (observed) {
            frame.attributes.src = uri;
            e.mutate([{type:"childList", addedNodes:[frame]}]);
            e.mutate([{type:"attributes", target:frame}]);
        } else {
            frame.src = uri;
        }
        assert.equal(e.messages.length, 1, op);
        assert.equal(e.messages[0].split("\n")[2], uri, op);
        const accepted = ((i >> 1) & 1) === 0;
        e.ack(accepted);
        e.ack(!accepted); // a late contradictory reply cannot change the first outcome
        assert.equal(observed ? frame.getAttribute("src") : frame.originalSrc,
                     observed || !accepted ? uri : undefined, op);
        assert.equal(e.messages.length, 1, op);
    }
}
// A2-04: Parent-owned AutoFirma intent:// envelopes enter the exact same verified bridge,
// while foreign intent:// packages/schemes pass through untouched.
{
    const e = environment(), frame = new e.Frame(), foreign = new e.Frame();
    const intentRequest = "intent://sign?op=sign&format=XAdES&algorithm=SHA1withRSA&dat=YWJj#Intent;scheme=afirma;package=es.gob.afirma;end";
    const foreignIntent = "intent://open?x=1#Intent;scheme=https;package=com.evil.app;end";
    frame.src = intentRequest;
    assert.equal(e.messages.length, 1);
    assert.equal(e.messages[0].split("\n")[2], intentRequest);
    e.ack(true);
    assert.equal(frame.originalSrc, undefined);
    foreign.src = foreignIntent;
    assert.equal(e.messages.length, 1);
    assert.equal(foreign.originalSrc, foreignIntent);
}
// A2-16: Document nonce is still published even when HTMLIFrameElement.prototype.src is non-configurable.
{
    const proto = {};
    Object.defineProperty(proto, "src", { configurable: false, writable: false, value: "" });
    const window = {
        HTMLIFrameElement: { prototype: proto },
        crypto: { getRandomValues(array) { array.fill(42); return array; } },
        FirmaMobileFrameAfirma: { postMessage() {} },
    };
    window.top = window;
    const context = vm.createContext({
        window, document: {}, location: { protocol: "https:" }, Uint8Array
    });
    vm.runInContext("(" + source + ")(1048576)", context);
    assert.match(window.FirmaMobileFrameDocumentId, /^[0-9a-f]{32}$/);
    assert.equal(Object.getOwnPropertyDescriptor(window, "FirmaMobileFrameDocumentId").writable, false);
    assert.equal(Object.getOwnPropertyDescriptor(window, "FirmaMobileFrameDocumentId").configurable, false);
}
process.stdout.write("document/frame scenarios passed\n");
"""


class AfirmaFrameHookTest(unittest.TestCase):
    @unittest.skipUnless(shutil.which("node"), "Node.js is required to execute the JavaScript hook")
    def test_document_owned_frame_hook_preserves_browser_boundaries(self):
        result = subprocess.run(
            ["node", "-e", NODE_TEST, str(SCRIPT)],
            capture_output=True, text=True, timeout=30,
        )
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)


if __name__ == "__main__":
    unittest.main()
