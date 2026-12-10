/* Document-start hook; native code verifies the top frame, origin, nonce and epoch. */
(function (maxUriChars) {
    "use strict";
    if (window !== window.top || location.protocol !== "https:") return;
    var bridge = window.FirmaMobileFrameAfirma;
    if (!bridge || typeof bridge.postMessage !== "function" ||
            !window.crypto || typeof window.crypto.getRandomValues !== "function") return;
    var random = new Uint8Array(16);
    window.crypto.getRandomValues(random);
    var documentId = Array.prototype.map.call(random, function (value) {
        return ("0" + value.toString(16)).slice(-2);
    }).join("");
    Object.defineProperty(window, "FirmaMobileFrameDocumentId", {
        value: documentId, writable: false, configurable: false
    });
    var prototype = window.HTMLIFrameElement && window.HTMLIFrameElement.prototype;
    if (!prototype) return;
    var src = Object.getOwnPropertyDescriptor(prototype, "src");
    var setAttribute = prototype.setAttribute;
    if (!src || typeof src.set !== "function" || !src.configurable ||
            typeof setAttribute !== "function") return;

    var active = true;
    var sequence = 0;
    var queue = [];
    var pending = null;
    var queuedChars = 0;
    var seen = new WeakMap();
    var getAttribute = prototype.getAttribute;
    var fallbackLimit = 64;
    var scanDeferred = false;
    function live() {
        return active && window === window.top && location.protocol === "https:" &&
            window.FirmaMobileFrameAfirma === bridge;
    }
    function isRecognizedAfirmaUri(value) {
        if (/^afirma:\/\//i.test(value)) return true;
        if (!/^intent:\/\//i.test(value)) return false;
        return /(?:^|[;#])scheme=afirma(?:;|$)/i.test(value) ||
            /(?:^|[;#])package=es\.gob\.afirma(?:;|$)/i.test(value);
    }
    function coerceSrcValue(value) {
        return typeof window.URL === "function" && value instanceof window.URL ? String(value) : value;
    }
    function valid(frame, value) {
        return live() && frame.ownerDocument === document && typeof value === "string" &&
            value.length <= maxUriChars && isRecognizedAfirmaUri(value);
    }
    function settle(entry, accepted) {
        queuedChars -= entry.value.length;
        if (!accepted) entry.fallbacks.forEach(function (fallback) {
            try { fallback(); } catch (_) { /* Browser fallback may reject an Attr owner. */ }
        });
    }
    function pump() {
        if (!live() || pending || !queue.length) return;
        var entry = queue.shift();
        pending = entry;
        entry.id = ("00000000" + (++sequence).toString(16)).slice(-8);
        try {
            bridge.postMessage(documentId + "\n" + entry.id + "\n" + entry.value);
            entry.timer = window.setTimeout(function () {
                if (pending === entry) complete(false);
            }, 7000);
        } catch (_) {
            pending = null;
            settle(entry, false);
            pump();
        }
    }
    function complete(accepted) {
        var entry = pending;
        if (!entry) return;
        pending = null;
        window.clearTimeout(entry.timer);
        settle(entry, accepted);
        pump();
        if (scanDeferred) { scanDeferred = false; scheduleScan(); }
    }
    bridge.onmessage = function (event) {
        if (!pending || typeof event.data !== "string") return;
        if (event.data === pending.id + ":accepted") complete(true);
        else if (event.data === pending.id + ":rejected") complete(false);
    };
    function forward(frame, value, fallback) {
        if (!valid(frame, value)) return false;
        var duplicate = pending && pending.value === value ? pending : queue.find(function (entry) {
            return entry.value === value;
        });
        if (duplicate) {
            if (fallback && duplicate.fallbacks.length >= fallbackLimit) return false;
            if (fallback) duplicate.fallbacks.push(fallback);
            return true;
        }
        if (queue.length >= 16 || queuedChars + value.length > maxUriChars) return false;
        queuedChars += value.length;
        queue.push({ value: value, fallbacks: fallback ? [fallback] : [] });
        pump();
        return true;
    }
    // A failed native admission restores the browser path, never destroys an
    // existing parser-created src. An intervening assignment wins over fallback.
    var versions = new WeakMap();
    function intercept(frame, value, original) {
        var version = {};
        versions.set(frame, version);
        return forward(frame, value, function () {
            if (versions.get(frame) === version) {
                seen.set(frame, value);
                original();
            }
        });
    }
    Object.defineProperty(prototype, "src", {
        get: src.get,
        set: function (value) {
            var frame = this;
            var original = function () { src.set.call(frame, value); };
            if (!intercept(frame, coerceSrcValue(value), original)) original();
        },
        enumerable: src.enumerable,
        configurable: src.configurable
    });
    function hookAttributeNode(methodName) {
        var original = prototype[methodName];
        if (typeof original !== "function") return;
        Object.defineProperty(prototype, methodName, {
            value: function (attribute) {
                var frame = this;
                if (attribute && attribute.namespaceURI == null &&
                        typeof attribute.name === "string" && attribute.name.toLowerCase() === "src" &&
                        (!attribute.ownerElement || attribute.ownerElement === frame) &&
                        intercept(frame, attribute.value, function () { original.call(frame, attribute); })) {
                    return frame.getAttributeNode("src");
                }
                return original.call(frame, attribute);
            },
            writable: true,
            configurable: true
        });
    }
    hookAttributeNode("setAttributeNode");
    hookAttributeNode("setAttributeNodeNS");
    Object.defineProperty(prototype, "setAttribute", {
        value: function (name, value) {
            var frame = this;
            var original = function () { setAttribute.call(frame, name, value); };
            if (typeof name !== "string" || name.toLowerCase() !== "src" ||
                    !intercept(frame, coerceSrcValue(value), original)) original();
        },
        writable: true,
        configurable: true
    });
    var setAttributeNS = prototype.setAttributeNS;
    if (typeof setAttributeNS === "function") {
        Object.defineProperty(prototype, "setAttributeNS", {
            value: function (namespace, name, value) {
                var frame = this;
                var original = function () { setAttributeNS.call(frame, namespace, name, value); };
                if ((namespace !== null && namespace !== "") || typeof name !== "string" ||
                        name.toLowerCase() !== "src" || !intercept(frame, coerceSrcValue(value), original)) {
                    original();
                }
            },
            writable: true,
            configurable: true
        });
    }

    // The browser's live iframe collection skips arbitrary ordinary DOM nodes.
    // Yield every 128 frames; a mutation during a sweep requests another pass.
    if (typeof window.MutationObserver !== "function") return;
    var scanTimer = null;
    var cursor = 0;
    var scanAgain = false;
    function inspect(frame) {
        if (!(frame instanceof window.HTMLIFrameElement) || frame.ownerDocument !== document || !frame.isConnected) return;
        var value = getAttribute.call(frame, "src");
        if (seen.get(frame) === value) return;
        if (!valid(frame, value)) { seen.delete(frame); return; }
        if (forward(frame, value, null)) seen.set(frame, value);
        else scanDeferred = true;
    }
    function scan() {
        scanTimer = null;
        if (!live()) return;
        var frames = document.getElementsByTagName("iframe");
        var end = Math.min(frames.length, cursor + 128);
        for (; cursor < end; cursor++) inspect(frames[cursor]);
        if (cursor < frames.length) scanTimer = window.setTimeout(scan, 0);
        else {
            cursor = 0;
            if (scanAgain) { scanAgain = false; scheduleScan(); }
        }
    }
    function scheduleScan() {
        if (!live()) return;
        if (scanTimer !== null) { scanAgain = true; return; }
        scanTimer = window.setTimeout(scan, 0);
    }
    var observer = new window.MutationObserver(scheduleScan);
    function arm() {
        if (!live()) return;
        observer.observe(document, { childList: true, subtree: true, attributes: true, attributeFilter: ["src"] });
        scheduleScan();
    }
    function hide() {
        active = false;
        observer.disconnect();
        if (scanTimer !== null) window.clearTimeout(scanTimer);
        scanTimer = null;
        cursor = 0;
        scanAgain = false;
        scanDeferred = false;
        if (pending) complete(false);
        queue.splice(0).forEach(function (entry) { settle(entry, false); });
    }
    window.addEventListener("pagehide", hide);
    window.addEventListener("pageshow", function () {
        if (!active) { active = true; arm(); }
    });
    arm();
})
