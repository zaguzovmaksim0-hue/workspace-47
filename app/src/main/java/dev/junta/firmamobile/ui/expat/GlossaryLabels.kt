package dev.junta.firmamobile.ui.expat

import dev.junta.firmamobile.profile.ExactOrigin
import org.json.JSONObject

/**
 * One synchronous read, in the top document only. No arbitrary selector, page text, URL path,
 * field or form ever crosses this boundary. Scope and the return channel are also checked in Kotlin.
 */
internal fun glossaryLabelScript(glossary: ExpatGlossary, origin: ExactOrigin): String {
    val dictionary = glossary.dictionary.entries.joinToString(",") { (key, id) -> "${JSONObject.quote(key)}:$id" }
    return """
        (() => {
          "use strict";
          try {
            if (self !== top || location.origin !== ${JSONObject.quote(origin.serialized)} ||
                !isSecureContext || document.visibilityState !== "visible" || document.designMode === "on" ||
                document.contentType !== "text/html" || document.readyState !== "complete" ||
                !document.body) return null;

            const names = {__proto__:null,$dictionary};
            const seen = {__proto__:null};
            const ids = [];
            const max = $MAX_GLOSSARY_LABEL;
            const end = performance.now() + 32;
            let nodes = 480, labels = 72;
            const within = () => --nodes >= 0 && performance.now() <= end && ids.length < $MAX_PAGE_TERMS;
            const candidate = /^(?:BUTTON|H[1-6]|LABEL)$/;
            const inline = /^(?:SPAN|B|I|EM|STRONG|SMALL|U|ABBR|MARK)$/;
            const field = /^(?:INPUT|TEXTAREA|OUTPUT|SELECT|OPTION|DATALIST)$/;
            const media = /^(?:IFRAME|FRAME|OBJECT|EMBED|CANVAS|VIDEO|AUDIO|SVG|MATH)$/i;
            const excluded = /^(?:SCRIPT|TEMPLATE|STYLE|NOSCRIPT)$/;
            $READ_VISIBLE_LABEL
            const visit = (element, depth) => {
              if (depth > 24 || field.test(element.tagName) || media.test(element.tagName) ||
                  excluded.test(element.tagName) || element.isContentEditable) return;
              if (candidate.test(element.tagName)) { --labels; read(element); return; }
              for (let n = element.firstChild; n; n = n.nextSibling) {
                if (labels <= 0 || !within()) return;
                if (n.nodeType === 1) visit(n, depth + 1);
              }
            };
            visit(document.body, 0);
            return ids;
          } catch (_) { return null; }
        })()
    """.trimIndent()
}

private const val READ_VISIBLE_LABEL = """
    const vp = window.visualViewport;
    const left = vp ? vp.offsetLeft : 0, upper = vp ? vp.offsetTop : 0;
    const right = left + (vp ? vp.width : innerWidth), bottom = upper + (vp ? vp.height : innerHeight);
    const visible = (element) => {
      if (element.isContentEditable) return false;
      const s = getComputedStyle(element);
      return s.display !== "none" && s.visibility === "visible" && s.contentVisibility !== "hidden" &&
             +s.opacity > 0.05 && s.filter === "none" && s.color !== "rgba(0, 0, 0, 0)" &&
             s.webkitTextFillColor !== "rgba(0, 0, 0, 0)" &&
             (!s.webkitTextSecurity || s.webkitTextSecurity === "none");
    };
    const rendered = (text, owner) => {
      const range = document.createRange();
      range.selectNodeContents(text);
      const rects = range.getClientRects();
      if (!rects.length || rects.length > 6) return false;
      for (const r of rects) {
        if (!within() || r.width < 1 || r.height < 1 || r.left < left || r.top < upper ||
            r.right > right || r.bottom > bottom) return false;
        for (const t of [0.1,0.5,0.9]) {
          const hit = document.elementFromPoint(r.left + t*r.width, r.top + r.height/2);
          if (!hit || !owner.contains(hit)) return false;
        }
      }
      return true;
    };
    const read = (owner) => {
      for (let p = owner; p; p = p.parentElement) if (!within() || !visible(p)) return;
      let phrase = "";
      const collect = (element, depth) => {
        if (depth > 4) return false;
        for (let n = element.firstChild; n; n = n.nextSibling) {
          if (!within()) return false;
          if (n.nodeType === 3) {
            if (n.length + phrase.length > max) return false;
            if (!n.length) continue;
            if (!rendered(n, owner)) return false;
            phrase += n.data;
          } else if (n.nodeType !== 1 || !inline.test(n.tagName) || !visible(n) ||
                     !collect(n, depth + 1)) return false;
        }
        return true;
      };
      if (!collect(owner, 0) || !phrase.length || !within()) return;
      const key = phrase.normalize("NFC").toLowerCase().replace(/[\t\n\r \u00a0\u202f]+/g," ")
        .replace(/^ | $/g,"").replace(/[‐‑–—]/g,"-").replace(/á/g,"a").replace(/é/g,"e")
        .replace(/í/g,"i").replace(/ó/g,"o").replace(/[úü]/g,"u");
      const id = names[key];
      if (id && !seen[id]) { seen[id] = true; ids[ids.length] = id; }
    };
"""
