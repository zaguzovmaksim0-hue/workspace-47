
  function isSupportedUri(value) {
    if (typeof value !== "string" || value.length === 0 || value.length > maxUriChars) {
      return false;
    }
    const prefix = value.slice(0, 16).toLowerCase();
    return prefix.startsWith("afirma:") || prefix.startsWith("intent:");
  }

  function observeSupportedUriBranch(value) {
    if (!isSupportedUri(value)) {
      return false;
    }
    const branch = value.slice(0, 7).toLowerCase().startsWith("intent:") ?
      "INTENT" : "AFIRMA";
    observeBranch(branch);
    return true;
  }

  function forwardUri(value) {
    if (!observeSupportedUriBranch(value)) {
      return false;
    }
    if (!bridge || typeof bridge.postMessage !== "function") {
      return false;
    }
    const uriRequestId = secureRequestId();
    if (!uriRequestId) {
      return false;
    }
    try {
      bridge.postMessage(JSON.stringify({
        type: "AFIRMA_URI",
        requestId: uriRequestId,
        documentId: window.FirmaMobileFrameDocumentId || null,
        uri: value
      }));
      return true;
    } catch (_) {
      return false;
    }
  }

  Object.defineProperty(window, "__jfmDispatchAfirmaUri", {
    value: forwardUri,
    writable: false,
    configurable: false
  });

  const originalOpen = window.open;
  window.open = function(url, ...args) {
    if (typeof url === "string" && forwardUri(url)) {
      return null;
    }
    return Reflect.apply(originalOpen, window, [url, ...args]);
  };

  const NativeWebSocket = window.WebSocket;
  if (typeof NativeWebSocket === "function") {
    const NativeURL = typeof URL === "function" ? URL : null;
    const nativeUrlProto = NativeURL && NativeURL.prototype;
    const nativeUrlProtocolDesc = nativeUrlProto ?
      Object.getOwnPropertyDescriptor(nativeUrlProto, "protocol") : null;
    const nativeUrlHostnameDesc = nativeUrlProto ?
      Object.getOwnPropertyDescriptor(nativeUrlProto, "hostname") : null;
    const nativeUrlProtocolGetter = nativeUrlProtocolDesc && nativeUrlProtocolDesc.get;
    const nativeUrlHostnameGetter = nativeUrlHostnameDesc && nativeUrlHostnameDesc.get;
    const NativeDOMException = typeof DOMException === "function" ? DOMException : Error;
    const nativeReflectConstruct = Reflect.construct;
    const nativeCall = Function.prototype.call;
    const nativeToLowerCase = String.prototype.toLowerCase;
    const nativeReplace = String.prototype.replace;
    const nativeEndsWith = String.prototype.endsWith;
    const nativeRegExpTest = RegExp.prototype.test;
    const trailingDotsPattern = /\.+$/;
    const ipv4LoopbackPattern = /^(?:127|0)(?:\.\d{1,3}){3}$/;
    const ipv6LoopbackPattern =
      /^\[::(?:ffff:)?(?:(?:127|0)(?:\.\d{1,3}){3}|7f[0-9a-f]{2}:[0-9a-f]{1,4}|[0-9a-f]{1,2}:[0-9a-f]{1,4})\]$/;

    function isBlockedLoopbackHost(hostname) {
      const lowered = nativeCall.call(nativeToLowerCase, hostname);
      const host = nativeCall.call(nativeReplace, lowered, trailingDotsPattern, "");
      return host === "localhost" || nativeCall.call(nativeEndsWith, host, ".localhost") ||
        nativeCall.call(nativeRegExpTest, ipv4LoopbackPattern, host) ||
        host === "[::1]" || host === "[0:0:0:0:0:0:0:1]" ||
        host === "[::]" || host === "[0:0:0:0:0:0:0:0]" ||
        nativeCall.call(nativeRegExpTest, ipv6LoopbackPattern, host);
    }

    function isBlockedLoopbackWebSocket(urlString) {
      if (!NativeURL) {
        return true;
      }
      let parsed;
      try {
        parsed = new NativeURL(urlString, window.location.href);
      } catch (_) {
        try {
          parsed = new NativeURL(urlString);
        } catch (__) {
          return false;
        }
      }
      try {
        const protocol = typeof nativeUrlProtocolGetter === "function" ?
          nativeCall.call(nativeUrlProtocolGetter, parsed) : parsed.protocol;
        if (typeof protocol !== "string") {
          return true;
        }
        if (protocol !== "ws:" && protocol !== "wss:" &&
            protocol !== "http:" && protocol !== "https:") {
          return false;
        }
        const rawHostname = typeof nativeUrlHostnameGetter === "function" ?
          nativeCall.call(nativeUrlHostnameGetter, parsed) : parsed.hostname;
        if (typeof rawHostname !== "string" || rawHostname.length === 0) {
          return true;
        }
        return isBlockedLoopbackHost(rawHostname);
      } catch (_) {
        return true;
      }
    }

    function JfmWebSocket(url, protocols) {
      if (arguments.length === 0) {
        return nativeReflectConstruct(NativeWebSocket, [], new.target || JfmWebSocket);
      }
      const urlString = String(url);
      if (isBlockedLoopbackWebSocket(urlString)) {
        observeBranch("WEBSOCKET");
        throw new NativeDOMException("Local signing WebSocket blocked", "SecurityError");
      }
      const args = protocols === undefined ? [urlString] : [urlString, protocols];
      return nativeReflectConstruct(NativeWebSocket, args, new.target || JfmWebSocket);
    }
    Object.setPrototypeOf(JfmWebSocket, NativeWebSocket);
    JfmWebSocket.prototype = NativeWebSocket.prototype;
    Object.defineProperty(window, "WebSocket", {
      value: JfmWebSocket,
      writable: false,
      configurable: false
    });
  }
})();
