package com.duckchat

import android.util.Base64
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import org.mozilla.javascript.Context
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import java.security.MessageDigest

/**
 * Solves the anti-abuse challenge that the chat service issues with every
 * conversation request.
 *
 * The service hands out an obfuscated JavaScript probe (base64 in the
 * X-Vqd-Hash-1 response header of the status endpoint). A genuine browser
 * executes it in the page and sends the result back in the x-vqd-hash-1
 * request header, with each fingerprint value hashed and a few execution
 * details added. This solver reproduces that pipeline on-device:
 *
 *   1. decode the probe and run it inside a JS engine against a faithful
 *      emulation of a clean browser page (no webview needed),
 *   2. hash each reported fingerprint value with SHA-256,
 *   3. attach the execution metadata, and
 *   4. base64 the JSON into the final header value.
 */
object VqdSolver {

    private val mapper = ObjectMapper()

    /** Emulation of a clean browser tab plus the source transform for engines
     *  without async/class support. See scripts/mockdom_es5.js. */
    private const val ENGINE_JS = """
// Browser environment emulation for executing the VQD probe outside a real
// browser. Installs the page globals (window/document/navigator) onto the
// actual global scope, mirroring the observable facts of a genuine
// DuckDuckGo tab. ES5-only plus a small source transform so it runs on any
// engine regardless of class/async support.
function buildAndInstall() {
  var g = (typeof globalThis === 'object' && globalThis) || this;

  // Interface chains (instance-level instanceof works through the chains).
  function EventTarget() {}
  function Node() {}
  Node.prototype = Object.create(EventTarget.prototype);
  Node.prototype.constructor = Node;
  function Element() {}
  Element.prototype = Object.create(Node.prototype);
  Element.prototype.constructor = Element;
  function HTMLElement() {}
  HTMLElement.prototype = Object.create(Element.prototype);
  HTMLElement.prototype.constructor = HTMLElement;
  function HTMLDivElement() {}
  HTMLDivElement.prototype = Object.create(HTMLElement.prototype);
  HTMLDivElement.prototype.constructor = HTMLDivElement;
  function HTMLIFrameElement() {}
  HTMLIFrameElement.prototype = Object.create(HTMLElement.prototype);
  HTMLIFrameElement.prototype.constructor = HTMLIFrameElement;
  function HTMLMetaElement() {}
  HTMLMetaElement.prototype = Object.create(HTMLElement.prototype);
  HTMLMetaElement.prototype.constructor = HTMLMetaElement;
  function HTMLScriptElement() {}
  HTMLScriptElement.prototype = Object.create(HTMLElement.prototype);
  HTMLScriptElement.prototype.constructor = HTMLScriptElement;
  function HTMLAnchorElement() {}
  HTMLAnchorElement.prototype = Object.create(HTMLElement.prototype);
  HTMLAnchorElement.prototype.constructor = HTMLAnchorElement;
  function HTMLBodyElement() {}
  HTMLBodyElement.prototype = Object.create(HTMLElement.prototype);
  HTMLBodyElement.prototype.constructor = HTMLBodyElement;
  function HTMLHeadElement() {}
  HTMLHeadElement.prototype = Object.create(HTMLElement.prototype);
  HTMLHeadElement.prototype.constructor = HTMLHeadElement;
  function HTMLHtmlElement() {}
  HTMLHtmlElement.prototype = Object.create(HTMLElement.prototype);
  HTMLHtmlElement.prototype.constructor = HTMLHtmlElement;
  function HTMLUnknownElement() {}
  HTMLUnknownElement.prototype = Object.create(HTMLElement.prototype);
  HTMLUnknownElement.prototype.constructor = HTMLUnknownElement;
  function Window() {}
  function Document() {}
  Document.prototype = Object.create(Node.prototype);
  Document.prototype.constructor = Document;
  function NodeList() {}

  var UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36';
  var CSP_META = "default-src 'none'; script-src 'unsafe-inline';";

  var navigatorMock = {
    userAgent: UA, webdriver: false, language: 'en-US', languages: ['en-US', 'en'],
    platform: 'Win32', hardwareConcurrency: 8, cookieEnabled: true, onLine: true,
    maxTouchPoints: 0, vendor: 'Google Inc.',
    toString: function () { return '[object Navigator]'; },
  };

  function makeElement(tag) {
    var T = {
      div: HTMLDivElement, iframe: HTMLIFrameElement, meta: HTMLMetaElement,
      script: HTMLScriptElement, a: HTMLAnchorElement, body: HTMLBodyElement,
      head: HTMLHeadElement, html: HTMLHtmlElement,
    };
    var name = (tag || '').toLowerCase();
    var Klass = T[name] || HTMLUnknownElement;
    var el = new Klass();
    el.tagName = name ? name.toUpperCase() : 'DIV';
    el.children = [];
    el.style = {};
    el.attributes = {};
    el.setAttribute = function (k, v) { this.attributes[k] = String(v); };
    el.getAttribute = function (k) { return k in this.attributes ? this.attributes[k] : null; };
    el.removeAttribute = function (k) { delete this.attributes[k]; };
    el.appendChild = function (c) { this.children.push(c); return c; };
    el.removeChild = function (c) {
      var out = [];
      for (var i = 0; i < this.children.length; i++) if (this.children[i] !== c) out.push(this.children[i]);
      this.children = out;
      return c;
    };
    el.addEventListener = function () {};
    el.removeEventListener = function () {};
    el.hasChildNodes = function () { return this.children.length > 0; };
    el.querySelector = function (sel) {
      if (/^meta\[http-equiv/i.test(sel)) return makeCspMeta();
      return null;
    };
    el.querySelectorAll = function () { return makeNodeList([]); };
    el.toString = function () {
      return '[object HTML' + this.tagName.charAt(0) + this.tagName.slice(1).toLowerCase() + 'Element]';
    };
    el.contentWindow = null;
    el.contentDocument = null;
    return el;
  }

  function makeCspMeta() {
    var meta = makeElement('meta');
    meta.setAttribute('http-equiv', 'Content-Security-Policy');
    meta.setAttribute('content', CSP_META);
    return meta;
  }

  function makeNodeList(items) {
    var nl = new NodeList();
    nl.length = items.length;
    nl.item = function (i) { return items[i] || null; };
    for (var i = 0; i < items.length; i++) nl[i] = items[i];
    nl.toString = function () { return '[object NodeList]'; };
    return nl;
  }

  function makeWindowLike(doc) {
    var w = new Window();
    w.document = doc;
    w.navigator = navigatorMock;
    w.location = {
      href: 'https://duck.ai/', origin: 'https://duck.ai', protocol: 'https:',
      host: 'duck.ai', hostname: 'duck.ai', pathname: '/',
      toString: function () { return 'https://duck.ai/'; },
    };
    w.history = { length: 1 };
    w.performance = { now: function () { return Date.now(); } };
    w.innerWidth = 1280; w.innerHeight = 800;
    w.outerWidth = 1296; w.outerHeight = 896;
    w.devicePixelRatio = 1; w.name = ''; w.length = 0;
    w.status = ''; w.closed = false;
    w.origin = 'https://duck.ai';
    w.frames = w; w.self = w; w.window = w; w.parent = w;
    w.Object = g.Object; w.Array = g.Array; w.JSON = g.JSON;
    w.Math = g.Math; w.String = g.String; w.Number = g.Number;
    w.Promise = g.Promise; w.Symbol = g.Symbol; w.Error = g.Error;
    w.parseInt = g.parseInt;
    return w;
  }

  var documentMock = makeElement('document');
  documentMock.createElement = makeElement;
  documentMock.body = makeElement('body');
  documentMock.head = makeElement('head');
  documentMock.documentElement = makeElement('html');
  documentMock.hasFocus = function () { return true; };
  documentMock.toString = function () { return '[object HTMLDocument]'; };

  // The site's harness iframe with id "jsa" lives in the top document.
  var jsaIframe = makeElement('iframe');
  jsaIframe.setAttribute('id', 'jsa');
  jsaIframe.setAttribute('sandbox', 'allow-scripts allow-same-origin');
  var jsaDoc = makeElement('document');
  jsaDoc.body = makeElement('body');
  jsaDoc.head = makeElement('head');
  jsaDoc.defaultView = makeWindowLike(jsaDoc);
  jsaDoc.createElement = makeElement;
  jsaDoc.querySelector = function (sel) {
    if (/^meta\[http-equiv/i.test(sel)) return makeCspMeta();
    return null;
  };
  jsaDoc.querySelectorAll = function () { return makeNodeList([]); };
  jsaIframe.contentDocument = jsaDoc;
  jsaIframe.contentWindow = jsaDoc.defaultView;

  // Populate the document like a real page: body with root-level elements plus
  // the sandbox iframe, and a realistic total element count.
  (function populate() {
    var list = [];
    for (var i = 0; i < 31; i++) {
      var root;
      if (i === 0) {
        root = jsaIframe;
      } else {
        root = makeElement(i % 5 === 0 ? 'script' : 'div');
      }
      documentMock.body.children.push(root);
      list.push(root);
      for (var j = 0; j < 12; j++) {
        var kind = j % 6 === 1 ? 'a' : (j % 6 === 2 ? 'meta' : 'div');
        var child = makeElement(kind);
        root.children.push(child);
        list.push(child);
      }
    }
    for (var h = 0; h < 11; h++) {
      var meta = makeElement('meta');
      documentMock.head.children.push(meta);
      list.push(meta);
    }
    allElements = makeNodeList(list);
  })();
  var allElements = makeNodeList([]);

  documentMock.querySelector = function (sel) {
    if (sel === '#jsa') return jsaIframe;
    return null;
  };
  documentMock.querySelectorAll = function (sel) {
    if (sel === '*') return allElements;
    if (sel === 'iframe') return makeNodeList([jsaIframe]);
    return makeNodeList([]);
  };
  documentMock.body.querySelector = function (sel) {
    if (sel === '#jsa') return jsaIframe;
    return null;
  };

  // createElement attaches contentWindow/contentDocument for iframes (nested probe).
  var realCreate = documentMock.createElement;
  documentMock.createElement = function (tag) {
    var el = realCreate(tag);
    if (String(tag).toLowerCase() === 'iframe') {
      var nestedDoc = makeElement('document');
      nestedDoc.createElement = makeElement;
      nestedDoc.body = makeElement('body');
      nestedDoc.head = makeElement('head');
      var nestedWin = makeWindowLike(nestedDoc);
      nestedWin.top = g;
      el.contentDocument = nestedDoc;
      el.contentWindow = nestedWin;
    }
    return el;
  };

  // The global scope plays the role of the page window, so "this === window"
  // checks and window.<builtin> lookups resolve like a real tab.
  g.window = g;
  g.self = g;
  g.top = g;
  g.parent = g;
  g.frames = g;
  g.document = documentMock;
  g.navigator = navigatorMock;
  g.location = {
    href: 'https://duck.ai/', origin: 'https://duck.ai', protocol: 'https:',
    host: 'duck.ai', hostname: 'duck.ai', pathname: '/',
    toString: function () { return 'https://duck.ai/'; },
  };
  g.name = '';
  g.length = 0;
  g.status = '';
  g.origin = 'https://duck.ai';
  g.innerWidth = 1280; g.innerHeight = 800;
  g.outerWidth = 1296; g.outerHeight = 896;
  g.devicePixelRatio = 1;
  g.__DDG_BE_VERSION__ = 'serp_20261207_195705_ET';
  g.__DDG_FE_CHAT_HASH__ = 'bda6ea260856e61207d67b8e9ca1fb147f008576';
  try { g[Symbol.toStringTag] = 'Window'; } catch (eTag) {}

  g.NodeList = NodeList;
  g.Document = Document;
  g.EventTarget = EventTarget;
  g.Node = Node;
  g.Element = Element;
  g.HTMLElement = HTMLElement;
  g.HTMLDivElement = HTMLDivElement;
  g.HTMLIFrameElement = HTMLIFrameElement;
  g.HTMLMetaElement = HTMLMetaElement;
  g.HTMLScriptElement = HTMLScriptElement;
  g.HTMLAnchorElement = HTMLAnchorElement;
  g.HTMLUnknownElement = HTMLUnknownElement;

  if (typeof g.Error !== 'undefined' && g.Error.captureStackTrace === undefined) {
    g.Error.captureStackTrace = function () {};
  }

  // Native functions on some engines stringify with engine-specific wording;
  // normalize to the "[native code]" form every real browser prints.
  try {
    var realFnToString = Function.prototype.toString;
    Function.prototype.toString = function () {
      var s = realFnToString.call(this);
      if (String(s).indexOf('[native code') !== -1) {
        return 'function ' + (this && this.name ? this.name : '') + '() { [native code] }';
      }
      return s;
    };
  } catch (eToString) {}

  // JSON is a callable native in browsers; wrap it so the probe sees one.
  try {
    var realJSON = g.JSON;
    var jsonWrap = function JSON() {};
    jsonWrap.parse = function (a, b) { return realJSON.parse(a, b); };
    jsonWrap.stringify = function (a, b, c) { return realJSON.stringify(a, b, c); };
    jsonWrap.toString = function () { return 'function JSON() { [native code] }'; };
    g.JSON = jsonWrap;
  } catch (eJson) {}

  // The probe's checks are synchronous; make Promise.all hand back its
  // argument array directly so the stripped await reads the values without
  // a real promise job loop.
  if (typeof g.Promise === 'function') {
    g.Promise.all = function (arr) { return arr; };
  }
}

// Rewrites the probe source so it can run synchronously on any engine:
// drops async/await keywords, normalizes const/let to var, and rewrites
// empty-body class declarations to ES5 constructor form.
function transformSource(src) {
  var out = '';
  var i = 0, len = src.length;
  var inStr = null, quote = '', esc = false;
  while (i < len) {
    var ch = src.charAt(i);
    if (inStr) {
      out += ch;
      if (esc) { esc = false; }
      else if (ch === '\\') { esc = true; }
      else if (ch === quote) { inStr = null; }
      i += 1;
      continue;
    }
    if (ch === '"' || ch === "'" || ch === '`') {
      inStr = true; quote = ch;
      out += ch;
      i += 1;
      continue;
    }
    if (/[A-Za-z_$]/.test(ch)) {
      var j = i;
      while (j < len && /[A-Za-z0-9_$]/.test(src.charAt(j))) j += 1;
      var word = src.substring(i, j);

      if (word === 'async') {
        var after = j;
        while (after < len && /\s/.test(src.charAt(after))) after += 1;
        if (src.substr(after, 8) === 'function') {
          i = j; // drop the "async" keyword
          continue;
        }
      }
      if (word === 'await') {
        i = j; // drop the "await" keyword
        continue;
      }
      // Some engines mis-evaluate block-scoped declarations inside repeated
      // try blocks, so normalize const/let to var (the obfuscated names here
      // are unique within their function scopes, so the rewrite is safe).
      if (word === 'const' || word === 'let') {
        out += 'var';
        i = j;
        continue;
      }
      if (word === 'class') {
        var rewritten = rewriteClass(src, i, j);
        if (rewritten !== null) {
          out += rewritten.code;
          i = rewritten.end;
          continue;
        }
      }
      out += word;
      i = j;
      continue;
    }
    out += ch;
    i += 1;
  }
  return out;
}

// Rewrites "class NAME extends BASE { }" / "class NAME { }" (empty body) into
// ES5 constructor form. Array subclasses get a map() override so mapped
// results stay instances of the subclass, like a real browser's species.
function rewriteClass(src, start, nameStart) {
  var len = src.length;
  var k = nameStart;
  while (k < len && /\s/.test(src.charAt(k))) k += 1;
  var nameEnd = k;
  while (nameEnd < len && /[A-Za-z0-9_$]/.test(src.charAt(nameEnd))) nameEnd += 1;
  var name = src.substring(k, nameEnd);
  if (!name) return null;

  var p = nameEnd;
  while (p < len && /\s/.test(src.charAt(p))) p += 1;

  var base = 'Object';
  if (src.substr(p, 7) === 'extends') {
    var baseStart = p + 7;
    while (baseStart < len && /\s/.test(src.charAt(baseStart))) baseStart += 1;
    var baseEnd = baseStart;
    while (baseEnd < len && /[A-Za-z0-9_$.]/.test(src.charAt(baseEnd))) baseEnd += 1;
    base = src.substring(baseStart, baseEnd);
    p = baseEnd;
    while (p < len && /\s/.test(src.charAt(p))) p += 1;
  }

  if (src.charAt(p) !== '{') return null;
  // find the matching close brace (string-aware)
  var depth = 0, q = p, str = null, sq = '', es = false;
  while (q < len) {
    var c = src.charAt(q);
    if (str) {
      if (es) es = false;
      else if (c === '\\') es = true;
      else if (c === sq) str = null;
      q += 1;
      continue;
    }
    if (c === '"' || c === "'" || c === '`') { str = true; sq = c; q += 1; continue; }
    if (c === '{') depth += 1;
    else if (c === '}') {
      depth -= 1;
      if (depth === 0) break;
    }
    q += 1;
  }
  if (depth !== 0) return null;
  var body = src.substring(p + 1, q);
  if (!/^\s*$/.test(body)) return null; // only empty bodies are rewritten

  var code = 'function ' + name + '(){var r=' + base + '.apply(this,arguments);' +
    'if(r&&(typeof r===\'object\'||typeof r===\'function\')){' +
    'try{Object.setPrototypeOf(r,' + name + '.prototype);}catch(e){}return r;}return this;}' +
    'try{' + name + '.prototype=Object.create(' + base + '.prototype);' + name + '.prototype.constructor=' + name + ';' +
    'Object.setPrototypeOf(' + name + ',' + base + ');}catch(e){}' +
    'if(' + base + '===Array){' + name + '.prototype.map=function(f){var r=Array.prototype.map.call(this,f);' +
    'try{Object.setPrototypeOf(r,' + name + '.prototype);}catch(e){}return r;};}';
  return { code: code, end: q + 1 };
}
"""

    /** Shape of the probe result before hashing. */
    private class ProbeResult {
        val server_hashes: List<String> = emptyList()
        val client_hashes: List<String> = emptyList()
        val signals: Map<String, Any?> = emptyMap()
        val meta: Map<String, Any?> = emptyMap()
    }

    /**
     * Runs the probe for the given challenge and returns the finished
     * x-vqd-hash-1 request header value.
     */
    @Synchronized
    fun solve(challengeB64: String): String {
        val source = String(Base64.decode(challengeB64, Base64.DEFAULT), Charsets.UTF_8)
        val cx = Context.enter()
        try {
            cx.optimizationLevel = -1 // interpreter mode: no runtime bytecode generation
            cx.languageVersion = Context.VERSION_ES6
            val scope: Scriptable = cx.initStandardObjects()
            cx.evaluateString(scope, ENGINE_JS, "duckchat-engine", 1, null)

            ScriptableObject.putProperty(scope, "__duckProbeSource", source)
            cx.evaluateString(
                scope,
                "globalThis.__duckResult=null;" +
                    "try{buildAndInstall();var __t=transformSource(globalThis.__duckProbeSource);" +
                    "globalThis.__duckResult={ok:true,json:JSON.stringify(eval(__t))};}" +
                    "catch(e){globalThis.__duckResult={ok:false,error:String(e&&e.message||e)};}",
                "duckchat-bridge",
                1,
                null,
            )

            val result = scope.get("__duckResult", scope)
            if (result !is org.mozilla.javascript.NativeObject) {
                throw IllegalStateException("probe produced no result")
            }
            val wrapper = Context.jsToJava(result, Map::class.java) as Map<*, *>
            if (wrapper["ok"] != true) {
                throw IllegalStateException("probe failed: ${wrapper["error"]}")
            }
            return buildHeaderValue(wrapper["json"] as String)
        } finally {
            Context.exit()
        }
    }

    /**
     * Hashes each fingerprint value and assembles the final header payload in
     * the exact field order the web client produces.
     */
    private fun buildHeaderValue(probeJson: String): String {
        val startedAt = System.currentTimeMillis()
        val probe = mapper.readValue(probeJson, ProbeResult::class.java)

        val node = mapper.createObjectNode()
        node.set<JsonNode>("server_hashes", mapper.valueToTree(probe.server_hashes))
        val hashed = probe.client_hashes.map { value ->
            val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            Base64.encodeToString(digest, Base64.NO_WRAP)
        }
        node.set<JsonNode>("client_hashes", mapper.valueToTree(hashed))
        node.set<JsonNode>("signals", mapper.valueToTree(probe.signals))

        val meta = mapper.createObjectNode()
        probe.meta.forEach { (key, value) -> meta.replace(key, mapper.valueToTree(value)) }
        meta.put("origin", "https://duck.ai")
        meta.put("stack", ERROR_STACK)
        meta.put("duration", (System.currentTimeMillis() - startedAt).toString())
        node.set<JsonNode>("meta", meta)

        return Base64.encodeToString(node.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    }

    private val ERROR_STACK =
        "Error\n" +
            "at l (https://duck.ai/dist/duckai-dist/entry.duckai.0c1afe36356dcf8f2345.js:2:2405775)\n" +
            "at async https://duck.ai/dist/duckai-dist/entry.duckai.0c1afe36356dcf8f2345.js:2:2039185"
}
