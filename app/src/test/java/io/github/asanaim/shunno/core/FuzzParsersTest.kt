package io.github.asanaim.shunno.core

import io.github.asanaim.shunno.core.download.DownloadEngine
import io.github.asanaim.shunno.core.download.FileNames
import io.github.asanaim.shunno.core.download.Segment
import io.github.asanaim.shunno.core.filter.FilterEngine
import io.github.asanaim.shunno.core.filter.FilterParser
import io.github.asanaim.shunno.core.filter.FilterStats
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * Random hostile input to every parser (parity with the Windows edition's fuzz_parsers.rs). A
 * parser may reject input, but it must not throw, and its output must keep its invariants.
 */
class FuzzParsersTest {
    private val rnd = Random(20261127)
    private val alphabet = "aZ09.-_:/?#[]@!$&'()*+,;=%~^|\\\"<>{} \t\n\u0000‮কধ😀"
    private val fragments = listOf("||", "^", "$", "##", "#@#", "@@", "http://", "https://", "[", "]", "filename*=", "UTF-8''", "%E0%A6", "\"", ";", "bytes ", "/", "*", "domain=", "~", "0.0.0.0 ")

    private fun hostile(): String {
        val sb = StringBuilder()
        repeat(rnd.nextInt(60)) {
            if (rnd.nextInt(4) == 0) sb.append(fragments[rnd.nextInt(fragments.size)]) else sb.append(alphabet[rnd.nextInt(alphabet.length)])
        }
        return sb.toString()
    }

    @Test fun parsersNeverThrow() {
        val engine = SearchEngine.DEFAULT
        val builder = FilterEngine.Builder()
        val stats = FilterStats()
        repeat(30_000) {
            val s = hostile()
            Hosts.hostOf(s)
            Hosts.schemeOf(s)
            Hosts.isPublicHost(s.take(40))
            UrlResolver.resolve(s, engine)?.let { out ->
                assertTrue(out, out.startsWith("https://") || out.startsWith("http://") || out == "about:blank")
            }
            UrlSanitizer.sanitize(s)
            UrlSanitizer.sanitize("https://e.com/?$s")
            SearchEngine.validateCustomTemplate(s)
            FileNames.fromContentDisposition("attachment;$s")
            FileNames.fromUrl(s)
            val name = FileNames.sanitize(s)
            assertTrue(name, name.isNotEmpty() && name.none { it in "/\\:*?\"<>|" || it.code < 0x20 || it == '‮' })
            DownloadEngine.parseContentRangeTotal(s, 0)
            Segment.decode(s)
            FilterParser.parseLine(s, builder, stats)
        }
        val e = builder.build()
        repeat(5_000) { e.shouldBlock("https://" + hostile(), hostile().take(20)) }
        repeat(2_000) {
            val bytes = ByteArray(rnd.nextInt(200)).also { rnd.nextBytes(it) }
            FilterEngine.read(bytes.inputStream(), "k")
        }
    }
}
