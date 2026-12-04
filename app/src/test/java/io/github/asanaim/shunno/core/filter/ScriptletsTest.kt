package io.github.asanaim.shunno.core.filter

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class ScriptletsTest {
    /** The shipped library (generated from the Windows scriptlets.rs). */
    private val lib: Scriptlets.Library by lazy {
        val o = JSONObject(File("src/main/assets/windows/scriptlets.json").readText())
        val map = HashMap<String, Scriptlets.Impl>()
        val a = o.getJSONArray("scriptlets")
        for (i in 0 until a.length()) {
            val it = a.getJSONObject(i)
            val impl = it.getJSONArray("names").let { n -> Scriptlets.Impl(it.getString("fn"), it.getString("src"), n.getString(0)) }
            val names = it.getJSONArray("names")
            for (j in 0 until names.length()) map[names.getString(j)] = impl
        }
        Scriptlets.Library(o.getString("helpers"), map)
    }

    private fun engine(vararg rules: String): FilterEngine {
        val b = FilterEngine.Builder(lib)
        val st = FilterStats()
        rules.forEach { FilterParser.parseLine(it, b, st) }
        return b.build()
    }

    @Test fun libraryHasAllWindowsScriptlets() {
        assertEquals(17, lib.byName.values.toSet().size)
        assertNotNull(lib.canonical("set"))
        assertNotNull(lib.canonical("aopr.js"))
        assertNull(lib.canonical("trusted-set-constant"))
    }

    @Test fun parsesArgumentsWithEscapesAndQuotes() {
        val call = Scriptlets.parseCall("+js(set, ads.enabled, false)", lib)!!
        assertEquals(listOf("set-constant.js", "ads.enabled", "false"), call.split('\u0001'))
        val c2 = Scriptlets.parseCall("+js(nostif, 'a\\, b', 300)", lib)!!
        assertEquals(listOf("no-setTimeout-if.js", "a, b", "300"), c2.split('\u0001'))
        assertNull(Scriptlets.parseCall("+js(trusted-set-cookie, x, y)", lib))
        assertNull(Scriptlets.parseCall("+js(unknown-thing)", lib))
    }

    @Test fun siteRulesApplyToSubdomainsAndExceptionsRemoveThem() {
        val e = engine(
            "example.com,~shop.example.com##+js(set, a.b, true)",
            "example.com##+js(aopr, adBlock)",
            "news.example.com#@#+js(aopr, adBlock)",
            "##+js(set, generic, true)",
        )
        assertEquals(2, e.scriptletCalls("www.example.com").size)
        assertEquals(1, e.scriptletCalls("news.example.com").size)
        assertTrue(e.scriptletCalls("shop.example.com").none { it.contains("a.b") })
        assertTrue(e.scriptletCalls("other.org").isEmpty())
        val all = engine("example.com##+js(set, a.b, true)", "example.com#@#+js()")
        assertTrue(all.scriptletCalls("example.com").isEmpty())
    }

    @Test fun cosmeticExceptionUnhides() {
        val e = engine("##.ad-banner", "example.com##.promo", "example.com#@#.ad-banner", "example.com#@#.promo")
        assertEquals("", e.cosmeticCss("example.com", listOf("ad-banner", "promo"), emptyList()))
        assertTrue(e.cosmeticCss("other.org", listOf("ad-banner"), emptyList()).contains(".ad-banner"))
    }

    @Test fun engineCacheKeepsScriptletsAndExceptions() {
        val e = engine("example.com##+js(set, a.b, true)", "example.com#@#.x", "##.x")
        val out = java.io.ByteArrayOutputStream()
        e.write(out, "k")
        val r = FilterEngine.read(out.toByteArray().inputStream(), "k")!!
        assertEquals(1, r.scriptletCalls("example.com").size)
        assertEquals("", r.cosmeticCss("example.com", listOf("x"), emptyList()))
    }

    @Test fun youtubeIsSkippedAndStringsAreSafe() {
        assertTrue(Scriptlets.skipHost("www.youtube.com"))
        assertFalse(Scriptlets.skipHost("example.com"))
        assertEquals("\"a\\\"\\\\\\u003c/script>\\u2028\"", Scriptlets.jsString("a\"\\</script>\u2028"))
    }

    @Test fun pageScriptRunsInNode() {
        val node = listOf("/usr/bin/node", "/usr/local/bin/node").firstOrNull { File(it).canExecute() }
        assumeTrue(node != null)
        val calls = engine("example.com##+js(set, shunnoTest.flag, true)").scriptletCalls("example.com")
        val code = Scriptlets.pageScript("example.com", calls, lib)!!
        val f = File.createTempFile("scriptlet", ".js")
        f.writeText(
            "globalThis.window=globalThis;window.top=window;globalThis.location={hostname:'example.com'};" +
                "globalThis.shunnoTest={};\n$code\nif(shunnoTest.flag!==true)throw new Error('not set');console.log('ok');",
        )
        val p = ProcessBuilder(node, f.path).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        assertEquals(out, 0, p.waitFor())
        assertTrue(out.contains("ok"))
        f.delete()
    }

    @Test fun typedExceptionsAndNarrowBlocksAreSkipped() {
        val st = FilterStats()
        val b = FilterEngine.Builder(lib)
        FilterParser.parseLine("@@||tracker.com^\$image", b, st)
        FilterParser.parseLine("||beacon.example^\$ping", b, st)
        FilterParser.parseLine("||ads.example^\$script,third-party", b, st)
        assertEquals(2, st.unsupported)
        val e = b.build()
        assertTrue(e.shouldBlock("https://ads.example/x.js", "site.org"))
        assertFalse(e.shouldBlock("https://beacon.example/p", "site.org"))
    }

    @Test fun excludedSubdomainKeepsElement() {
        val e = engine("example.com,~shop.example.com##.ad-box")
        assertTrue(e.cosmeticCss("www.example.com", listOf("ad-box"), emptyList()).contains(".ad-box"))
        assertEquals("", e.cosmeticCss("shop.example.com", listOf("ad-box"), emptyList()))
    }
}
