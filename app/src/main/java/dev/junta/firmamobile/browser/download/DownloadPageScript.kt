package dev.junta.firmamobile.browser.download

import java.security.SecureRandom

/** Document-start helper for the top HTTPS frame. It keeps references to the
 * page's own recent Blob objects and a short-lived description of the last
 * non-sensitive POST form, so that a download the page started can be saved.
 * Because Android WebView document-start scripts execute in the page's main JS
 * world, [HANDLE] is frozen/non-configurable and gated by a per-WebView token as
 * defense-in-depth against unauthenticated page access and slot exhaustion. */
internal object DownloadPageScript {
    const val HANDLE = "window.__firmaMobileDownloads"
    const val CHUNK_BYTES = 384 * 1024

    /** Maximum lifetime of a cached non-sensitive POST form while waiting for Chromium's
     * download callback. If a server exceeds this window or the document unloads via
     * pagehide/unload, the entry is cleared and FormRead fails closed as unsupported. */
    const val FORM_AGE_MS = 30_000
    private const val BLOB_AGE_MS = 120_000
    private const val TOKEN_BYTES = 24
    private const val ASCII_SPACE = 0x20
    private const val TOKEN_PLACEHOLDER = "__FIRMA_DOWNLOAD_TOKEN__"
    private val TOKEN_REGEX = Regex("[0-9a-f]{48}")
    private val HANDLE_CHECK = "(typeof $HANDLE === 'object' && $HANDLE !== null)"
    private val random = SecureRandom()

    fun newToken(): String = ByteArray(TOKEN_BYTES).also(random::nextBytes)
        .joinToString("") { "%02x".format(it) }

    fun formCall(token: String, url: String): String {
        requireToken(token)
        return "$HANDLE_CHECK ? $HANDLE.form('$token', ${quoteJs(url)}) : null"
    }

    fun readCall(token: String, url: String, id: String): String {
        requireToken(token)
        return "$HANDLE_CHECK ? $HANDLE.read('$token', ${quoteJs(url)}, ${quoteJs(id)}) : false"
    }

    fun pollCall(token: String, id: String, url: String): String {
        requireToken(token)
        return "$HANDLE_CHECK ? $HANDLE.poll('$token', ${quoteJs(id)}, ${quoteJs(url)}) : 'missing'"
    }

    fun chunkCall(token: String, id: String, offset: Long, length: Int): String {
        requireToken(token)
        return "$HANDLE_CHECK ? $HANDLE.chunk('$token', ${quoteJs(id)}, $offset, $length) : null"
    }

    fun doneCall(token: String, id: String): String {
        requireToken(token)
        return "$HANDLE_CHECK && $HANDLE.done('$token', ${quoteJs(id)})"
    }

    fun source(token: String): String {
        requireToken(token)
        return TEMPLATE.replace(TOKEN_PLACEHOLDER, token)
    }

    private fun requireToken(token: String) {
        require(TOKEN_REGEX.matches(token)) { "Invalid download bridge token" }
    }

    private fun quoteJs(value: String): String = buildString(value.length + 2) {
        append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\u2028' -> append("\\u2028")
                '\u2029' -> append("\\u2029")
                else -> if (ch.code < ASCII_SPACE) append("\\u%04x".format(ch.code)) else append(ch)
            }
        }
        append('"')
    }

    private val TEMPLATE: String = """
(function () {
  'use strict';
  try {
    if (window.top !== window || location.protocol !== 'https:' || window.__firmaMobileDownloads) return;
    var TOKEN = '$TOKEN_PLACEHOLDER';
    var stringify = JSON.stringify;
    var now = Date.now;
    var setTimer = setTimeout;
    var clearTimer = clearTimeout;
    var encodeUri = encodeURIComponent;
    var nativeFetch = typeof window.fetch === 'function' ? window.fetch.bind(window) : null;
    var MAX = ${DocumentDownloadPlan.MAX_BYTES}, MAX_FORM = ${FormSubmission.MAX_BODY};
    var AGE = $BLOB_AGE_MS, FORM_AGE = $FORM_AGE_MS, CHUNK = $CHUNK_BYTES;
    var blobs = new Map(), held = 0, names = new Map(), reads = new Map();
    var lastForm = null, lastFormTimer = 0;
    var SENSITIVE_NAME =
      /(?:^|[^a-z0-9])(pass(word|wd|phrase)?|pwd|contrasen[a\u00f1]|pin|otp|secret)(?:$|[^a-z0-9])/i;
    var SENSITIVE_AC = /\b(current-password|new-password|one-time-code|cc-number|cc-csc)\b/;
    function authorized(candidate) { return typeof candidate === 'string' && candidate === TOKEN; }
    function clearLastForm() {
      lastForm = null;
      if (lastFormTimer) { clearTimer(lastFormTimer); lastFormTimer = 0; }
    }
    function isSensitiveField(control, name) {
      if (control) {
        var type = String(control.type || '').toLowerCase();
        if (type === 'password') return true;
        var ac = control.getAttribute ? String(control.getAttribute('autocomplete') || '').toLowerCase() : '';
        if (SENSITIVE_AC.test(ac)) return true;
      }
      return SENSITIVE_NAME.test(String(name || ''));
    }
    function hasSensitiveInputs(form) {
      var controls = form.elements || [];
      for (var i = 0; i < controls.length; i++) {
        if (isSensitiveField(controls[i], controls[i].name)) return true;
      }
      return false;
    }
    function forget(url) {
      var blob = blobs.get(url);
      if (blob) { held -= blob instanceof Blob ? blob.size : 0; blobs.delete(url); }
    }
    var create = URL.createObjectURL;
    URL.createObjectURL = function (object) {
      var url = create.apply(this, arguments);
      try {
        if (object instanceof Blob) {
          blobs.set(url, object.size <= MAX ? object : { tooLarge: true });
          if (object.size <= MAX) held += object.size;
          while (blobs.size > 16 || held > 2 * MAX) forget(blobs.keys().next().value);
        }
      } catch (e) {}
      return url;
    };
    var revoke = URL.revokeObjectURL;
    URL.revokeObjectURL = function (url) {
      // The page may revoke right after starting its download; the Blob
      // object itself stays readable for a short time.
      try { if (blobs.has(url)) setTimer(function () { forget(url); }, AGE); } catch (e) {}
      return revoke.apply(this, arguments);
    };
    function rememberName(anchor) {
      try {
        if (anchor && anchor.hasAttribute && anchor.hasAttribute('download')) {
          names.set(anchor.href.split('#')[0], { name: anchor.getAttribute('download') || '', at: now() });
          if (names.size > 16) names.delete(names.keys().next().value);
        }
      } catch (e) {}
    }
    var anchorClick = HTMLAnchorElement.prototype.click;
    HTMLAnchorElement.prototype.click = function () {
      rememberName(this);
      return anchorClick.apply(this, arguments);
    };
    document.addEventListener('click', function (event) {
      var node = event.target;
      while (node && node.nodeName !== 'A') node = node.parentNode;
      rememberName(node);
    }, true);
    function remember(form, submitter) {
      try {
        if (!(form instanceof HTMLFormElement)) return;
        var method = ((submitter && submitter.getAttribute('formmethod')) ||
          form.getAttribute('method') || 'get').toLowerCase();
        if (method !== 'post') return;
        if (hasSensitiveInputs(form)) { clearLastForm(); return; }
        var action = submitter && submitter.hasAttribute('formaction') ? submitter.formAction : form.action;
        var enctype = ((submitter && submitter.getAttribute('formenctype')) ||
          form.getAttribute('enctype') || '').toLowerCase();
        var data;
        try { data = submitter ? new FormData(form, submitter) : new FormData(form); }
        catch (e) {
          data = new FormData(form);
          if (submitter && submitter.name) data.append(submitter.name, submitter.value || '');
        }
        var entries = [], files = false, size = 0, sensitive = false;
        data.forEach(function (value, name) {
          if (sensitive) return;
          if (isSensitiveField(null, name)) { sensitive = true; return; }
          if (typeof value === 'string') { entries.push([name, value]); size += name.length + value.length; }
          else { if (value.size > 0 || value.name) files = true; entries.push([name, '', 'file']); }
        });
        if (sensitive || size > MAX_FORM) { clearLastForm(); return; }
        var charset = (form.getAttribute('accept-charset') || '').trim().split(/[\s,]+/)[0] ||
          document.characterSet || 'UTF-8';
        clearLastForm();
        lastForm = {
          action: action, enctype: enctype, charset: charset,
          entries: entries, files: files, at: now()
        };
        lastFormTimer = setTimer(clearLastForm, FORM_AGE);
      } catch (e) { clearLastForm(); }
    }
    window.addEventListener('submit', function (event) { remember(event.target, event.submitter); }, true);
    var submit = HTMLFormElement.prototype.submit;
    HTMLFormElement.prototype.submit = function () { remember(this, null); return submit.apply(this, arguments); };
    // Clear on document teardown only; beforeunload fires before attachment responses arrive.
    window.addEventListener('pagehide', clearLastForm, true);
    window.addEventListener('unload', clearLastForm, true);
    function release(id) {
      var state = reads.get(id);
      if (!state) return;
      reads.delete(id);
      clearTimer(state.timer);
      state.controller.abort();
      if (state.reader) state.reader.abort();
      state.blob = null;
      delete state.chunk;
    }
    Object.defineProperty(window, '__firmaMobileDownloads', {
      enumerable: false, configurable: false, writable: false,
      value: Object.freeze(Object.assign(Object.create(null), {
        form: function (token, url) {
          if (!authorized(token)) return null;
          var form = lastForm;
          if (!form || now() - form.at > FORM_AGE ||
              String(form.action).split('#')[0] !== String(url).split('#')[0]) return null;
          clearLastForm();
          return stringify(form);
        },
        read: function (token, url, id) {
          if (!authorized(token)) return false;
          if (reads.size >= 2 || reads.has(id)) return false;
          var state = { state: 'pending', next: 0, controller: new AbortController() };
          reads.set(id, state);
          state.timer = setTimer(function () { release(id); }, 2 * AGE);
          var blob = blobs.get(url);
          if (blob && blob.tooLarge) { state.state = 'too-large'; return true; }
          var source = blob ? Promise.resolve(blob) : (nativeFetch ?
            nativeFetch(url, { signal: state.controller.signal }) :
            Promise.reject(new Error('fetch unavailable')))
            .then(function (response) { return response.blob(); });
          source.then(function (value) {
            if (reads.get(id) !== state) return;
            if (value.size > MAX) { state.state = 'too-large'; return; }
            state.blob = value;
            state.state = 'ready';
          }).catch(function () { state.state = 'error'; });
          return true;
        },
        poll: function (token, id, url) {
          if (!authorized(token)) return 'missing';
          var state = reads.get(id);
          if (!state) return 'missing';
          if (state.state !== 'ready') return state.state;
          var name = names.get(String(url).split('#')[0]);
          var label = name && now() - name.at < AGE ? name.name : '';
          return 'ready:' + state.blob.size + ':' + encodeUri(state.blob.type || '') +
            ':' + encodeUri(label);
        },
        chunk: function (token, id, offset, length) {
          if (!authorized(token)) return 'error';
          var state = reads.get(id);
          if (!state || state.state !== 'ready') return 'error';
          if (!Number.isSafeInteger(offset) || offset !== state.next ||
              length !== Math.min(CHUNK, state.blob.size - offset) || length <= 0) return 'error';
          if (state.chunk !== undefined) {
            var data = state.chunk;
            delete state.chunk;
            state.next += length;
            return 'chunk:' + offset + ':' + length + ':' + data;
          }
          if (state.reader) return 'pending';
          var reader = new FileReader();
          state.reader = reader;
          reader.onload = function () {
            if (reads.get(id) !== state) return;
            state.reader = null;
            var text = String(reader.result), comma = text.indexOf(',');
            if (comma < 0) { state.state = 'error'; return; }
            state.chunk = text.substring(comma + 1);
          };
          reader.onerror = reader.onabort = function () { state.reader = null; state.state = 'error'; };
          try { reader.readAsDataURL(state.blob.slice(offset, offset + length)); }
          catch (e) { state.reader = null; state.state = 'error'; return 'error'; }
          return 'pending';
        },
        done: function (token, id) {
          if (!authorized(token)) return;
          release(id);
        }
      }))
    });
  } catch (e) {}
})();
""".trimIndent()
}
