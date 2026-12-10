
  const probeDocumentId = secureRequestId();
  Object.defineProperty(window, "__jfmProbeDocumentId", {
    value: probeDocumentId,
    writable: false,
    configurable: false
  });

  function notifyNativeDocumentReady() {
    const isStaBatchDocument = isMelillaBatchDocument();
    const isLugoBatchDocument = matchesLugoBatchDocument();
    const isCaibBatchDocument = caibRequestToken() !== null;
    if (!functionalSigningEnabled || (!isStaBatchDocument && !isLugoBatchDocument && !isCaibBatchDocument) ||
        !bridge || typeof bridge.postMessage !== "function" ||
        !probeDocumentId) {
      return;
    }
    try {
      bridge.postMessage(JSON.stringify({
        type: "MINIAPPLET_DOCUMENT_READY",
        documentId: probeDocumentId
      }));
    } catch (_) {
      // Native lifecycle binding remains fail-closed if registration is unavailable.
    }
  }

  notifyNativeDocumentReady();

  function safeToken(value) {
    return typeof value === "string" && safeTokenPattern.test(value) ? value : null;
  }

  function argumentLength(value) {
    if (typeof value === "string") {
      return Math.min(value.length, maxArgumentLength);
    }
    if (value instanceof ArrayBuffer) {
      return Math.min(value.byteLength, maxArgumentLength);
    }
    if (ArrayBuffer.isView(value)) {
      return Math.min(value.byteLength, maxArgumentLength);
    }
    return 0;
  }

  function postProbeMessage(message) {
    if (!probe || typeof probe.postMessage !== "function") {
      return;
    }
    try {
      probe.postMessage(JSON.stringify(message));
    } catch (_) {
      // Diagnostics must never replace the portal method's return value or exception.
    }
  }

  function triggerPublicJuntaAccessForProbe() {
    if (!probe || typeof probe.postMessage !== "function" || window.top !== window) {
      return;
    }
    if (window.location.protocol !== "https:" ||
        window.location.hostname !== "www.juntadeandalucia.es" ||
        window.location.pathname !==
          "/empleoformacionytrabajoautonomo/ovorion/auth/signInAutcertjs") {
      return;
    }
    const accessButton = document.getElementById("btnacceso");
    if (!(accessButton instanceof HTMLInputElement) ||
        accessButton.type !== "button" || accessButton.value.trim() !== "Acceder") {
      return;
    }
    accessButton.click();
  }

  function observeMiniAppletCall(call, args) {
    const limitedArgs = Array.from(args).slice(0, maxArguments);
    const observedRequestId = secureRequestId();
    if (!observedRequestId || !probeDocumentId) {
      return null;
    }
    postProbeMessage({
      type: "MINIAPPLET_OBSERVATION",
      documentId: probeDocumentId,
      requestId: observedRequestId,
      call,
      algorithm: call === "SIGN" ? safeToken(limitedArgs[1]) : null,
      format: call === "SIGN" ? safeToken(limitedArgs[2]) : null,
      argumentLengths: limitedArgs.map(argumentLength)
    });
    return observedRequestId;
  }

  function tryObserveMiniAppletCall(call, args) {
    try {
      return observeMiniAppletCall(call, args);
    } catch (_) {
      return null;
    }
  }

  function observeBranch(branch) {
    if (activeProbeRequestId === null) {
      return;
    }
    postProbeMessage({
      type: "RUNTIME_BRANCH_OBSERVATION",
      documentId: probeDocumentId,
      requestId: activeProbeRequestId,
      branch
    });
  }

  function completeMiniAppletCall(observedRequestId) {
    postProbeMessage({
      type: "MINIAPPLET_CALL_END",
      documentId: probeDocumentId,
      requestId: observedRequestId
    });
  }

  function wrapMiniAppletMethod(method, call) {
    if (typeof method !== "function" || wrappedMethods.has(method)) {
      return method;
    }
    function wrappedMiniAppletMethod(...args) {
      const observedRequestId = tryObserveMiniAppletCall(call, args);
      if (observedRequestId === null) {
        if (call === "SIGN" && interceptMiniAppletSign(args)) {
          return undefined;
        }
        if (call === "SELECT_CERTIFICATE" && interceptCertificateSelection(args)) {
          return undefined;
        }
        if (call === "BATCH_SIGN" && interceptMelillaBatchSign(args)) {
          return undefined;
        }
        if (call === "LUGO_BATCH_SIGN" && interceptLugoBatchSign(args)) {
          return undefined;
        }
        if (call === "CAIB_BATCH_SIGN" && interceptCaibBatchSign(args)) {
          return undefined;
        }
        if (interceptCaibSetupCall(call, args)) {
          return undefined;
        }
        if (interceptLugoSetupCall(call, args)) {
          return undefined;
        }
        if (interceptSevillaAtseSetupCall(call, args) || interceptUgrSetupCall(call, args)) {
          return undefined;
        }
        const result = Reflect.apply(method, this, args);
        if (call === "BATCH_CREATE") {
          rememberMelillaBatchCreate(args);
        } else if (call === "BATCH_ADD_DOCUMENT") {
          rememberMelillaBatchDocument(args);
        }
        return result;
      }
      const previousRequestId = activeProbeRequestId;
      activeProbeRequestId = observedRequestId;
      try {
        if ((call === "SIGN" && interceptMiniAppletSign(args)) ||
            (call === "SELECT_CERTIFICATE" && interceptCertificateSelection(args)) ||
            (call === "BATCH_SIGN" && interceptMelillaBatchSign(args)) ||
            (call === "LUGO_BATCH_SIGN" && interceptLugoBatchSign(args)) ||
            (call === "CAIB_BATCH_SIGN" && interceptCaibBatchSign(args)) ||
            interceptCaibSetupCall(call, args) ||
            interceptLugoSetupCall(call, args) ||
            interceptSevillaAtseSetupCall(call, args) ||
            interceptUgrSetupCall(call, args)) {
          return undefined;
        }
        const result = Reflect.apply(method, this, args);
        if (call === "BATCH_CREATE") {
          rememberMelillaBatchCreate(args);
        } else if (call === "BATCH_ADD_DOCUMENT") {
          rememberMelillaBatchDocument(args);
        }
        return result;
      } finally {
        activeProbeRequestId = previousRequestId;
        completeMiniAppletCall(observedRequestId);
      }
    }
    Object.defineProperty(wrappedMiniAppletMethod, "__jfmSignHook", {value: call === "SIGN"});
    wrappedMethods.add(wrappedMiniAppletMethod);
    return wrappedMiniAppletMethod;
  }

  function installMethodHook(target, name, call) {
    const descriptor = Object.getOwnPropertyDescriptor(target, name);
    if (descriptor && descriptor.get && installedMethodGetters.has(descriptor.get)) return;
    if (descriptor && descriptor.configurable === false) {
      if (descriptor.writable === true && typeof target[name] === "function") {
        target[name] = wrapMiniAppletMethod(target[name], call);
        notifyBadajozSignHook(call);
      }
      return;
    }
    let current = wrapMiniAppletMethod(target[name], call);
    Object.defineProperty(target, name, {
      enumerable: descriptor ? descriptor.enumerable : true,
      configurable: true,
      get() {
        return current;
      },
      set(value) {
        current = wrapMiniAppletMethod(value, call);
      }
    });
    installedMethodGetters.add(Object.getOwnPropertyDescriptor(target, name).get);
    if (typeof current === "function") notifyBadajozSignHook(call);
  }

  function wrapMiniApplet(
    value,
    includeUgrSetup = false,
    includeMelillaBatch = false,
    includeIsciiiCertificateSelection = false,
    includeLugoBatch = false,
    includeCaibBatch = false
  ) {
    if ((typeof value !== "object" || value === null) && typeof value !== "function") {
      return value;
    }
    try {
      installMethodHook(value, "sign", "SIGN");
      installMethodHook(value, "cargarMiniApplet", "LOAD");
      if (includeIsciiiCertificateSelection) {
        installMethodHook(value, "selectCertificate", "SELECT_CERTIFICATE");
      }
      installMelillaBatchMethodHooks(value, includeMelillaBatch);
      installLugoBatchMethodHooks(value, includeLugoBatch);
      installCaibBatchMethodHooks(value, includeCaibBatch);
      installSevillaAtseMethodHooks(value);
      installUgrMethodHooks(value, includeUgrSetup);
    } catch (_) {
      // A hostile/non-configurable object remains untouched and signing stays fail-closed.
    }
    return value;
  }

  const miniAppletDescriptor = Object.getOwnPropertyDescriptor(window, "MiniApplet");
  if (!miniAppletDescriptor || miniAppletDescriptor.configurable === true) {
    let miniApplet = wrapMiniApplet(window.MiniApplet, false, false, xSel, false, caibBatchCompatibilityEnabled);
    Object.defineProperty(window, "MiniApplet", {
      enumerable: true,
      configurable: true,
      get() {
        return miniApplet;
      },
      set(value) {
        miniApplet = wrapMiniApplet(value, false, false, xSel, false, caibBatchCompatibilityEnabled);
      }
    });
    const rewrapCurrentMiniApplet = stage => {
      // Some portal scripts replace the global with defineProperty after document-start.
      // Rewrap the object currently exposed by the page before its login button is used.
      miniApplet = wrapMiniApplet(window.MiniApplet, false, false, xSel, false, caibBatchCompatibilityEnabled);
      postShimDiagnostic(stage);
    };
    window.addEventListener("DOMContentLoaded", () => {
      rewrapCurrentMiniApplet("MINIAPPLET_DOMCONTENTLOADED_REWRAP");
    }, { once: true });
    window.addEventListener("load", () => {
      rewrapCurrentMiniApplet("MINIAPPLET_LOAD_REWRAP");
    }, { once: true });
  } else {
    wrapMiniApplet(window.MiniApplet, false, false, xSel, false, caibBatchCompatibilityEnabled);
  }

  const autoScriptDescriptor = Object.getOwnPropertyDescriptor(window, "AutoScript");
  if (!autoScriptDescriptor || autoScriptDescriptor.configurable === true) {
    let autoScript = wrapMiniApplet(window.AutoScript, ugrCompatibilityEnabled, melillaBatchCompatibilityEnabled, iSel || vSel || xSel, lugoBatchCompatibilityEnabled);
    Object.defineProperty(window, "AutoScript", {
      enumerable: true,
      configurable: true,
      get() {
        return autoScript;
      },
      set(value) {
        autoScript = wrapMiniApplet(
          value,
          ugrCompatibilityEnabled,
          melillaBatchCompatibilityEnabled,
          iSel || vSel || xSel,
          lugoBatchCompatibilityEnabled,
        );
      }
    });
    const rewrapCurrentAutoScript = () => {
      // Keep the hook on the object that the portal actually exposed after document-start.
      autoScript = wrapMiniApplet(
        window.AutoScript,
        ugrCompatibilityEnabled,
        melillaBatchCompatibilityEnabled,
        iSel || vSel || xSel,
        lugoBatchCompatibilityEnabled,
      );
      postShimDiagnostic("AUTOSCRIPT_REWRAP");
    };
    window.addEventListener("DOMContentLoaded", rewrapCurrentAutoScript, { once: true });
    window.addEventListener("load", rewrapCurrentAutoScript, { once: true });
  } else {
    wrapMiniApplet(
      window.AutoScript,
      ugrCompatibilityEnabled,
      melillaBatchCompatibilityEnabled,
      iSel || vSel || xSel,
      lugoBatchCompatibilityEnabled,
    );
  }

  if (functionalSigningEnabled) {
    let hookGuardTimer = null;
    let documentActive = true;
    const repairCurrentSigningLibraries = () => {
      if (!documentActive) return;
      try {
        wrapMiniApplet(window.MiniApplet, false, false, xSel, false, caibBatchCompatibilityEnabled);
        wrapMiniApplet(window.AutoScript, ugrCompatibilityEnabled, melillaBatchCompatibilityEnabled,
          iSel || vSel || xSel, lugoBatchCompatibilityEnabled);
        repairBadajozDiagnostics();
      } catch (_) {
        // A non-configurable or throwing page object is not forcibly replaced.
      }
    };
    const stopHookGuard = () => {
      if (hookGuardTimer !== null) window.clearInterval(hookGuardTimer);
      hookGuardTimer = null;
    };
    const startHookGuard = () => {
      if (!documentActive || document.visibilityState === "hidden") return;
      repairCurrentSigningLibraries();
      if (hookGuardTimer === null) {
        hookGuardTimer = window.setInterval(repairCurrentSigningLibraries, 500);
      }
    };
    // Capture runs before ordinary page click/submit handlers, not just after
    // DOMContentLoaded. Polling covers programmatic late library replacement.
    document.addEventListener("click", repairCurrentSigningLibraries, true);
    document.addEventListener("submit", repairCurrentSigningLibraries, true);
    document.addEventListener("load", repairCurrentSigningLibraries, true);
    document.addEventListener("visibilitychange", () => {
      if (document.visibilityState === "hidden") stopHookGuard(); else startHookGuard();
    });
    window.addEventListener("pagehide", () => { documentActive = false; stopHookGuard(); });
    window.addEventListener("pageshow", () => { documentActive = true; startHookGuard(); });
    installBadajozLateHooks();
    startHookGuard();
  }

  if (document.readyState === "loading") {
    window.addEventListener("DOMContentLoaded", triggerPublicJuntaAccessForProbe, {
      once: true
    });
  } else {
    queueMicrotask(triggerPublicJuntaAccessForProbe);
  }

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
