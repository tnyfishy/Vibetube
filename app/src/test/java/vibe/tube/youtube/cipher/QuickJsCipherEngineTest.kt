package vibe.tube.youtube.cipher

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickJsCipherEngineTest {

    @Test
    fun deciphersClosureScopedSigAndTransformsNInQuickJs() = runBlocking {
        val samplePlayerJs = """
            var _yt_player = {};
            (function(g) {
              var window = this;
              var q = {
                reverse: function(a) { a.reverse(); },
                swap: function(a, b) { var c = a[0]; a[0] = a[b % a.length]; a[b % a.length] = c; }
              };
              var helperPre = function(c, d, a) {
                return a.split('').slice(c).join('');
              };
              var decryptSig = function(a, b, s) {
                var arr = s.split('');
                q.reverse(arr);
                q.swap(arr, a + b);
                return arr.join('');
              };
              var nTransform = [function(a) {
                return 'tr_' + a.split('').reverse().join('');
              }];
              var run = function(c, h) {
                c && d.set(h.sp, b = decryptSig(1, 2, helperPre(2, 0, h.s)));
              };
              var runN = function(a) {
                var b = '';
                if ((b = a.get("n"))&&(b=nTransform[0](b))) return b;
                return b;
              };
              if (typeof window.atob('YWJj') !== 'string') throw new Error('atob missing');
              var u = new URL('https://www.youtube.com/watch?v=123');
              if (u.searchParams.get('v') !== '123') throw new Error('URL shim failed');
            })(this._yt_player);
        """.trimIndent()

        QuickJsCipherEngine().use { engine ->
            val ok = engine.loadScript(samplePlayerJs, "test1234")
            assertTrue("Expected QuickJS to load closure-scoped player.js", ok)
            assertTrue(engine.canDecipherSignature())
            assertTrue(engine.canTransformN())

            // helperPre(2, 0, "XXabcd") -> "abcd", reversed -> "dcba", swap(0, 3%4=3) -> "acbd"
            assertEquals("acbd", engine.decipherSignature("XXabcd"))
            assertEquals(
                mapOf(
                    "XXabcd" to "acbd",
                    "XXwxyz" to engine.decipherSignature("XXwxyz"),
                ),
                engine.decipherSignatures(listOf("XXabcd", "XXwxyz", "XXabcd")),
            )
            assertEquals("tr_dcba", engine.transformN("abcd"))
        }
    }

    @Test
    fun supportsModernUrlWrapperNFunction() = runBlocking {
        val wrapperJs = """
            var _yt_player = {};
            (function(g) {
              var wrapN = function(u) {
                try {
                  var nVal = (new g.Foo(u, !0)).get("n");
                  if (nVal) return "https://rr1---sn.googlevideo.com/videoplayback?n=wrapped_" + nVal + "&c=WEB";
                } catch(e) {}
                return u;
              };
              g.Foo = function(raw) {
                this.get = function(k) { return raw.indexOf('n=') >= 0 ? 'hello' : null; };
              };
              var decryptSig = function(a) { a = a.split(""); a.reverse(); return a.join(""); };
              var call = function(c, d, a) { c && d.set("sig", encodeURIComponent(decryptSig(a))); };
            })(_yt_player);
        """.trimIndent()

        // Wait: wrapN matches N_URL_WRAPPER_PATTERNS only if '/\?/n\?/' or Foo(u, !0)).get("n")
        QuickJsCipherEngine().use { engine ->
            val loaded = engine.loadScript(wrapperJs, "wrap5678")
            assertTrue(loaded)
            assertTrue(engine.canDecipherSignature())
            assertTrue(engine.canTransformN())

            assertEquals("cba", engine.decipherSignature("abc"))
            assertEquals("wrapped_hello", engine.transformN("hello"))
            assertEquals("wrapped_hello", engine.transformNUrl("https://rr1---sn.googlevideo.com/videoplayback?n=hello"))
        }
    }

    @Test
    fun supportsPathSegmentUrlWrapperNFunction() = runBlocking {
        val pathWrapperJs = """
            var _yt_player = {};
            (function(g) {
              var NUa = function(u) {
                try {
                  var m = (new g.Bar(u, !0)).get("n");
                  if (m) return "https://rr1---sn.googlevideo.com/videoplayback/n/path_" + m.split("").reverse().join("") + "/itag/18";
                } catch(e) {}
                return u;
              };
              g.Bar = function(raw) {
                this.get = function(k) {
                  if (k !== "n") return null;
                  var match = raw.match(/\/n\/([^\/]+)/);
                  return match ? match[1] : null;
                };
              };
            })(_yt_player);
        """.trimIndent()

        QuickJsCipherEngine().use { engine ->
            assertTrue(engine.loadScript(pathWrapperJs, "path9999"))
            assertTrue(engine.canTransformN())
            assertEquals("path_dcba", engine.transformN("abcd"))
            // When given a ?n= URL that the path-only wrapper returns unchanged, transformNUrl returns null.
            assertEquals(null, engine.transformNUrl("https://rr1---sn.googlevideo.com/videoplayback?n=abcd"))
        }
    }

    @Test
    fun returnsFalseCleanlyWhenFunctionsCannotBeExtracted() = runBlocking {
        QuickJsCipherEngine().use { engine ->
            assertFalse(engine.loadScript("var x = 1;", "empty000"))
            assertFalse(engine.canDecipherSignature())
            assertFalse(engine.canTransformN())
        }
    }
}
