package vibe.tube.youtube.cipher

import android.util.Log
import com.dokar.quickjs.QuickJs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Evaluates YouTube's `player.js` directly in an embedded QuickJS runtime off the main thread.
 * Handles both top-level functions and closure-scoped functions inside `_yt_player` IIFEs without
 * needing a WebView or remote decoding service.
 */
class QuickJsCipherEngine : AutoCloseable {

    private val mutex = Mutex()
    private var runtime: QuickJs? = null
    private var loadedHash: String? = null
    private var loadedSigInfo: FunctionNameExtractor.SigFunctionInfo? = null
    private var loadedNInfo: FunctionNameExtractor.NFunctionInfo? = null

    suspend fun loadScript(playerJs: String, playerHash: String? = null): Boolean = mutex.withLock {
        val hash = playerHash ?: FunctionNameExtractor.extractPlayerHash(playerJs) ?: playerJs.length.toString()
        if (runtime != null && runtime?.isClosed == false && loadedHash == hash) {
            return@withLock true
        }

        val sigInfo = FunctionNameExtractor.extractSigFunctionInfo(playerJs, hash)
        val nInfo = FunctionNameExtractor.extractNFunctionInfo(playerJs, hash)
        if (sigInfo == null && nInfo == null) {
            logWarn("QuickJS load skipped: neither sig nor n function found for hash=$hash")
            return@withLock false
        }

        resetLocked()
        return@withLock try {
            val qjs = QuickJs.create(Dispatchers.Default).apply {
                memoryLimit = MAX_MEMORY_BYTES
                maxStackSize = MAX_STACK_BYTES
                evaluationTimeoutMillis = EVAL_TIMEOUT_MS
            }
            qjs.evaluate<Any?>(DOM_SHIM_JS, "dom_shim.js")
            val instrumented = instrumentPlayerJs(playerJs, sigInfo, nInfo)
            qjs.evaluate<Any?>(instrumented, "player_$hash.js")

            val sigBound = sigInfo != null && qjs.evaluate<Boolean>("typeof globalThis.__vtSigFn === 'function'") == true
            val nBound = nInfo != null && qjs.evaluate<Boolean>("globalThis.__vtNFn !== undefined && globalThis.__vtNFn !== null") == true
            if (!sigBound && !nBound) {
                qjs.close()
                logWarn("QuickJS evaluated player.js ($hash) but failed to bind sig/n exports")
                false
            } else {
                runtime = qjs
                loadedHash = hash
                loadedSigInfo = sigInfo.takeIf { sigBound }
                loadedNInfo = nInfo.takeIf { nBound }
                logDebug("QuickJS loaded player.js hash=$hash sig=${sigInfo?.name}($sigBound) n=${nInfo?.name}($nBound)")
                true
            }
        } catch (t: Throwable) {
            logWarn("QuickJS load failed for hash=$hash: ${t.javaClass.simpleName}: ${t.message}")
            resetLocked()
            false
        }
    }

    suspend fun isReadyForHash(hash: String?): Boolean = mutex.withLock {
        val qjs = runtime
        qjs != null && !qjs.isClosed && (hash == null || loadedHash == hash) && (loadedSigInfo != null || loadedNInfo != null)
    }

    suspend fun canDecipherSignature(): Boolean = mutex.withLock {
        runtime != null && runtime?.isClosed == false && loadedSigInfo != null
    }

    suspend fun canTransformN(): Boolean = mutex.withLock {
        runtime != null && runtime?.isClosed == false && loadedNInfo != null
    }

    suspend fun decipherSignature(signature: String): String? = mutex.withLock {
        val qjs = runtime?.takeIf { !it.isClosed } ?: return@withLock null
        val info = loadedSigInfo ?: return@withLock null
        val escaped = jsStringLiteral(signature)
        val expr = buildSigInvocation(info, escaped)
        return@withLock try {
            val result = qjs.evaluate<String?>(expr, "decipher_sig.js")
            result?.takeIf { it.isNotEmpty() }
        } catch (t: Throwable) {
            logWarn("QuickJS sig decipher failed: ${t.message}")
            null
        }
    }

    /** Deciphers all unique [signatures] in a single QuickJS evaluation. */
    suspend fun decipherSignatures(signatures: List<String>): Map<String, String> = mutex.withLock {
        val unique = signatures.distinct()
        if (unique.isEmpty()) return@withLock emptyMap()
        val qjs = runtime?.takeIf { !it.isClosed } ?: return@withLock emptyMap()
        val info = loadedSigInfo ?: return@withLock emptyMap()
        val arrayLiteral = unique.joinToString(prefix = "[", postfix = "]", separator = ",") { jsStringLiteral(it) }
        val invocation = buildSigInvocation(info, "_s")
        val expr = "JSON.stringify($arrayLiteral.map(function(_s){try{var _r=$invocation;return (_r&&_r!==_s)?_r:null;}catch(_e){return null;}}))"
        return@withLock try {
            val raw = qjs.evaluate<String?>(expr, "decipher_sig_batch.js") ?: return@withLock emptyMap()
            val decoded = Json.decodeFromString<List<String?>>(raw)
            val out = LinkedHashMap<String, String>(unique.size)
            for (i in unique.indices) {
                val solved = decoded.getOrNull(i)
                if (!solved.isNullOrEmpty() && solved != unique[i]) {
                    out[unique[i]] = solved
                }
            }
            out
        } catch (t: Throwable) {
            logWarn("QuickJS batch sig decipher failed: ${t.message}")
            emptyMap()
        }
    }

    suspend fun transformN(nValue: String): String? = mutex.withLock {
        val qjs = runtime?.takeIf { !it.isClosed } ?: return@withLock null
        val info = loadedNInfo ?: return@withLock null
        return@withLock try {
            if (info.acceptsUrl) {
                val encoded = URLEncoder.encode(nValue, Charsets.UTF_8.name()).replace("+", "%20")
                val pathProbeUrl = "https://rr1---sn.googlevideo.com/videoplayback/n/$encoded/itag/18"
                val pathOut = qjs.evaluate<String?>(
                    "String(globalThis.__vtNFn(${jsStringLiteral(pathProbeUrl)}))",
                    "transform_n_path_url.js",
                )
                val fromPath = extractNParam(pathOut)?.takeIf {
                    it.isNotEmpty() && !it.startsWith("enhanced_except_") && it != nValue
                }
                if (fromPath != null) return@withLock fromPath

                val queryProbeUrl = "https://rr1---sn.googlevideo.com/videoplayback?n=$encoded"
                val queryOut = qjs.evaluate<String?>(
                    "String(globalThis.__vtNFn(${jsStringLiteral(queryProbeUrl)}))",
                    "transform_n_url.js",
                )
                extractNParam(queryOut)?.takeIf {
                    it.isNotEmpty() && !it.startsWith("enhanced_except_") && it != nValue
                }
            } else {
                val expr = when {
                    !info.constantArgs.isNullOrEmpty() -> {
                        val args = info.constantArgs.joinToString(",")
                        "String(globalThis.__vtNFn($args,${jsStringLiteral(nValue)}))"
                    }
                    info.arrayIndex != null -> {
                        "String(globalThis.__vtNFn[${info.arrayIndex}](${jsStringLiteral(nValue)}))"
                    }
                    else -> {
                        "String(globalThis.__vtNFn(${jsStringLiteral(nValue)}))"
                    }
                }
                val out = qjs.evaluate<String?>(expr, "transform_n.js")
                out?.takeIf { it.isNotEmpty() && !it.startsWith("enhanced_except_") }
            }
        } catch (t: Throwable) {
            logWarn("QuickJS n transform failed: ${t.message}")
            null
        }
    }

    suspend fun transformNUrl(url: String): String? = mutex.withLock {
        val qjs = runtime?.takeIf { !it.isClosed } ?: return@withLock null
        val info = loadedNInfo ?: return@withLock null
        if (!info.acceptsUrl) return@withLock null
        val inputN = extractNParam(url)
        return@withLock try {
            val out = qjs.evaluate<String?>(
                "String(globalThis.__vtNFn(${jsStringLiteral(url)}))",
                "transform_full_url.js",
            )
            extractNParam(out)?.takeIf {
                it.isNotEmpty() && !it.startsWith("enhanced_except_") && it != inputN
            }
        } catch (t: Throwable) {
            logWarn("QuickJS n url wrapper failed: ${t.message}")
            null
        }
    }

    override fun close() {
        runCatching { runtime?.close() }
        runtime = null
        loadedHash = null
        loadedSigInfo = null
        loadedNInfo = null
    }

    private fun resetLocked() {
        runCatching { runtime?.close() }
        runtime = null
        loadedHash = null
        loadedSigInfo = null
        loadedNInfo = null
    }

    internal companion object {
        private const val TAG = "QuickJsCipherEngine"
        private const val MAX_MEMORY_BYTES = 96L * 1024 * 1024
        private const val MAX_STACK_BYTES = 2L * 1024 * 1024
        private const val EVAL_TIMEOUT_MS = 5_000L

        private val YT_PLAYER_IIFE_TAIL = Regex("""\}\s*\)\s*\(\s*(?:this\.|window\.|globalThis\.)?_yt_player\s*\)\s*;?""")
        private val GENERIC_IIFE_TAIL = Regex("""\}\s*\)\s*\(\s*(?:typeof\s+_yt_player\b[^)]*|_yt_player|this|window|globalThis)?\s*\)\s*;?""")
        private val N_PATH_SEGMENT = Regex("""/n/([^/?#]+)""")
        private val N_QUERY_PARAM = Regex("""(?:^|[?&])n=([^&#]+)""")

        val shared: QuickJsCipherEngine by lazy { QuickJsCipherEngine() }

        internal fun instrumentPlayerJs(
            playerJs: String,
            sigInfo: FunctionNameExtractor.SigFunctionInfo?,
            nInfo: FunctionNameExtractor.NFunctionInfo?,
        ): String {
            val exportBlock = buildExportJs(sigInfo, nInfo)
            val tailSearchStart = (playerJs.length - 4_096).coerceAtLeast(0)
            val tail = playerJs.substring(tailSearchStart)
            val match = YT_PLAYER_IIFE_TAIL.findAll(tail).lastOrNull()
                ?: GENERIC_IIFE_TAIL.findAll(tail).lastOrNull()
            return if (match != null) {
                val splitAt = tailSearchStart + match.range.first
                buildString(playerJs.length + exportBlock.length + 32) {
                    append(playerJs, 0, splitAt)
                    append('\n')
                    append(exportBlock)
                    append('\n')
                    append(playerJs, splitAt, playerJs.length)
                    append('\n')
                    append(exportBlock)
                }
            } else {
                "$playerJs\n$exportBlock"
            }
        }

        private fun buildExportJs(
            sigInfo: FunctionNameExtractor.SigFunctionInfo?,
            nInfo: FunctionNameExtractor.NFunctionInfo?,
        ): String = buildString {
            append("try{")
            if (sigInfo != null) {
                append(resolveSymbolJs("__vtSigFn", sigInfo.name))
                if (sigInfo.preprocessFunc != null) {
                    append(resolveSymbolJs("__vtSigPreFn", sigInfo.preprocessFunc))
                }
            }
            if (nInfo != null) {
                append(resolveSymbolJs("__vtNFn", nInfo.name))
            }
            append("}catch(_vtErr){}")
        }

        private fun resolveSymbolJs(targetGlobal: String, symbol: String): String {
            val safeKey = jsStringLiteral(symbol)
            return "if(globalThis.$targetGlobal==null){" +
                "var _vtV=typeof $symbol!=='undefined'?$symbol:((typeof _yt_player!=='undefined'&&_yt_player)?_yt_player[$safeKey]:undefined);" +
                "if(_vtV==null&&typeof g!=='undefined'&&g)_vtV=g[$safeKey];" +
                "if(_vtV!=null)globalThis.$targetGlobal=_vtV;" +
                "}"
        }

        private fun buildSigInvocation(info: FunctionNameExtractor.SigFunctionInfo, escapedSig: String): String {
            val innerArg = if (info.preprocessFunc != null && info.preprocessArgs != null) {
                val preArgs = info.preprocessArgs.joinToString(",")
                if (preArgs.isNotEmpty()) "globalThis.__vtSigPreFn($preArgs,$escapedSig)" else "globalThis.__vtSigPreFn($escapedSig)"
            } else {
                escapedSig
            }
            val fullArgs = when {
                !info.constantArgs.isNullOrEmpty() -> "${info.constantArgs.joinToString(",")},$innerArg"
                info.constantArg != null -> "${info.constantArg},$innerArg"
                else -> innerArg
            }
            return "String(globalThis.__vtSigFn($fullArgs))"
        }

        private fun extractNParam(url: String?): String? {
            if (url.isNullOrBlank()) return null
            val raw = N_PATH_SEGMENT.find(url)?.groupValues?.get(1)
                ?: N_QUERY_PARAM.find(url)?.groupValues?.get(1)
                ?: return null
            return runCatching { URLDecoder.decode(raw, Charsets.UTF_8.name()) }.getOrDefault(raw)
        }

        private fun jsStringLiteral(value: String): String = buildString(value.length + 2) {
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
                    else -> append(ch)
                }
            }
            append('"')
        }

        private fun logDebug(msg: String) = runCatching { Log.d(TAG, msg) }
        private fun logWarn(msg: String) = runCatching { Log.w(TAG, msg) }

        private val DOM_SHIM_JS = """
            var globalThis = typeof globalThis !== 'undefined' ? globalThis : this;
            var window = globalThis;
            var self = globalThis;
            var top = globalThis;
            var parent = globalThis;
            var _yt_player = globalThis._yt_player || {};
            globalThis._yt_player = _yt_player;

            (function(g) {
              if (typeof g.atob !== 'function') {
                var chars = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/=';
                g.atob = function(input) {
                  var str = String(input).replace(/=+$/, '');
                  var output = '';
                  for (var bc = 0, bs = 0, buffer, i = 0; (buffer = str.charAt(i++)); ~buffer && (bs = bc % 4 ? bs * 64 + buffer : buffer, bc++ % 4) ? output += String.fromCharCode(255 & bs >> (-2 * bc & 6)) : 0) {
                    buffer = chars.indexOf(buffer);
                  }
                  return output;
                };
                g.btoa = function(input) {
                  var str = String(input);
                  var output = '';
                  for (var block = 0, charCode, i = 0, map = chars; str.charAt(i | 0) || (map = '=', i % 1); output += map.charAt(63 & block >> 8 - i % 1 * 8)) {
                    charCode = str.charCodeAt(i += 3 / 4);
                    block = block << 8 | charCode;
                  }
                  return output;
                };
              }
              if (typeof g.URLSearchParams !== 'function') {
                g.URLSearchParams = function(init) {
                  this._pairs = [];
                  if (typeof init === 'string') {
                    var q = init.charAt(0) === '?' ? init.slice(1) : init;
                    if (q) {
                      var parts = q.split('&');
                      for (var i = 0; i < parts.length; i++) {
                        var idx = parts[i].indexOf('=');
                        var k = idx >= 0 ? decodeURIComponent(parts[i].slice(0, idx).replace(/\+/g, ' ')) : decodeURIComponent(parts[i]);
                        var v = idx >= 0 ? decodeURIComponent(parts[i].slice(idx + 1).replace(/\+/g, ' ')) : '';
                        this._pairs.push([k, v]);
                      }
                    }
                  }
                };
                g.URLSearchParams.prototype.get = function(k) {
                  for (var i = 0; i < this._pairs.length; i++) if (this._pairs[i][0] === k) return this._pairs[i][1];
                  return null;
                };
                g.URLSearchParams.prototype.set = function(k, v) {
                  var updated = false;
                  var out = [];
                  for (var i = 0; i < this._pairs.length; i++) {
                    if (this._pairs[i][0] === k) {
                      if (!updated) { out.push([k, String(v)]); updated = true; }
                    } else out.push(this._pairs[i]);
                  }
                  if (!updated) out.push([k, String(v)]);
                  this._pairs = out;
                };
                g.URLSearchParams.prototype.has = function(k) { return this.get(k) !== null; };
                g.URLSearchParams.prototype.toString = function() {
                  var res = [];
                  for (var i = 0; i < this._pairs.length; i++) {
                    res.push(encodeURIComponent(this._pairs[i][0]) + '=' + encodeURIComponent(this._pairs[i][1]));
                  }
                  return res.join('&');
                };
              }
              if (typeof g.URL !== 'function') {
                g.URL = function(url, base) {
                  var full = String(url);
                  if (base && full.indexOf('://') < 0) full = String(base).replace(/\/+$/, '') + '/' + full.replace(/^\/+/, '');
                  var hashIdx = full.indexOf('#');
                  this.hash = hashIdx >= 0 ? full.slice(hashIdx) : '';
                  var noHash = hashIdx >= 0 ? full.slice(0, hashIdx) : full;
                  var qIdx = noHash.indexOf('?');
                  this.search = qIdx >= 0 ? noHash.slice(qIdx) : '';
                  var beforeQ = qIdx >= 0 ? noHash.slice(0, qIdx) : noHash;
                  var schemeEnd = beforeQ.indexOf('://');
                  this.protocol = schemeEnd >= 0 ? beforeQ.slice(0, schemeEnd + 1) : 'https:';
                  var rest = schemeEnd >= 0 ? beforeQ.slice(schemeEnd + 3) : beforeQ;
                  var slash = rest.indexOf('/');
                  this.host = slash >= 0 ? rest.slice(0, slash) : rest;
                  this.hostname = this.host.split(':')[0];
                  this.pathname = slash >= 0 ? rest.slice(slash) : '/';
                  this.origin = this.protocol + '//' + this.host;
                  this.searchParams = new g.URLSearchParams(this.search);
                };
                g.URL.prototype.toString = function() {
                  var s = this.searchParams.toString();
                  return this.origin + this.pathname + (s ? '?' + s : '') + this.hash;
                };
              }
              var noop = function() {};
              var el = function() {
                return {
                  style: {}, classList: { add: noop, remove: noop, contains: function(){ return false; } },
                  setAttribute: noop, getAttribute: function(){ return null; }, removeAttribute: noop,
                  appendChild: noop, removeChild: noop, insertBefore: noop,
                  addEventListener: noop, removeEventListener: noop, dispatchEvent: noop,
                  getElementsByTagName: function(){ return []; }, querySelectorAll: function(){ return []; },
                  getBoundingClientRect: function(){ return { top:0, left:0, right:0, bottom:0, width:0, height:0 }; },
                  innerHTML: '', textContent: '', src: '', href: ''
                };
              };
              g.location = g.location || {
                href: 'https://www.youtube.com/watch?v=dQw4w9WgXcQ',
                protocol: 'https:', host: 'www.youtube.com', hostname: 'www.youtube.com',
                origin: 'https://www.youtube.com', pathname: '/watch', search: '?v=dQw4w9WgXcQ', hash: '',
                toString: function() { return this.href; }
              };
              g.navigator = g.navigator || {
                userAgent: 'Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36',
                platform: 'Linux armv8l', language: 'en-US', languages: ['en-US', 'en'],
                vendor: 'Google Inc.', cookieEnabled: true, sendBeacon: function() { return true; }
              };
              g.document = g.document || {
                location: g.location, URL: g.location.href, domain: 'www.youtube.com', cookie: '',
                referrer: 'https://www.youtube.com/', readyState: 'complete', hidden: false, visibilityState: 'visible',
                documentElement: el(), head: el(), body: el(),
                createElement: el, createElementNS: el, createTextNode: function(){ return {}; }, createDocumentFragment: el,
                getElementById: function(){ return null; }, querySelector: function(){ return null; }, querySelectorAll: function(){ return []; },
                getElementsByTagName: function(){ return [el()]; }, getElementsByClassName: function(){ return []; },
                addEventListener: noop, removeEventListener: noop,
                createEvent: function(){ return { initEvent: noop }; }
              };
              g.screen = g.screen || { width: 1920, height: 1080, availWidth: 1920, availHeight: 1080, colorDepth: 24, pixelDepth: 24 };
              g.performance = g.performance || { now: function(){ return Date.now(); }, mark: noop, measure: noop };
              var memStorage = function() {
                var store = {};
                return {
                  getItem: function(k) { return Object.prototype.hasOwnProperty.call(store, k) ? store[k] : null; },
                  setItem: function(k, v) { store[k] = String(v); },
                  removeItem: function(k) { delete store[k]; },
                  clear: function() { store = {}; }
                };
              };
              if (!g.localStorage) g.localStorage = memStorage();
              if (!g.sessionStorage) g.sessionStorage = memStorage();
              if (!g.crypto) g.crypto = { getRandomValues: function(a) { for (var i = 0; i < a.length; i++) a[i] = (Math.random() * 256) | 0; return a; } };
              g.addEventListener = g.addEventListener || noop;
              g.removeEventListener = g.removeEventListener || noop;
              g.dispatchEvent = g.dispatchEvent || noop;
              g.matchMedia = g.matchMedia || function(q) { return { matches: false, media: q, addListener: noop, removeListener: noop }; };
              g.getComputedStyle = g.getComputedStyle || function() { return {}; };
              g.requestAnimationFrame = g.requestAnimationFrame || function() { return 0; };
              g.cancelAnimationFrame = g.cancelAnimationFrame || noop;
              g.setTimeout = g.setTimeout || function() { return 0; };
              g.clearTimeout = g.clearTimeout || noop;
              g.setInterval = g.setInterval || function() { return 0; };
              g.clearInterval = g.clearInterval || noop;
              g.XMLHttpRequest = g.XMLHttpRequest || function() { this.open = noop; this.send = noop; this.setRequestHeader = noop; };
              g.Image = g.Image || function() {};
              g.MutationObserver = g.MutationObserver || function() { this.observe = noop; this.disconnect = noop; };
              g.IntersectionObserver = g.IntersectionObserver || function() { this.observe = noop; this.disconnect = noop; };
              g.ResizeObserver = g.ResizeObserver || function() { this.observe = noop; this.disconnect = noop; };
            })(globalThis);
        """.trimIndent()
    }
}
