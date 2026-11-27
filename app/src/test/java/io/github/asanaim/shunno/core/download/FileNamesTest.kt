package io.github.asanaim.shunno.core.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileNamesTest {
    private val ext = mapOf("application/pdf" to "pdf", "image/png" to "png")

    @Test fun contentDisposition() {
        assertEquals("a b.pdf", FileNames.fromContentDisposition("attachment; filename=\"a b.pdf\""))
        assertEquals("plain.zip", FileNames.fromContentDisposition("attachment; filename=plain.zip"))
        assertEquals("বাংলা.pdf", FileNames.fromContentDisposition("attachment; filename=\"x.pdf\"; filename*=UTF-8''%E0%A6%AC%E0%A6%BE%E0%A6%82%E0%A6%B2%E0%A6%BE.pdf"))
        assertEquals("q\"uote.txt", FileNames.fromContentDisposition("attachment; filename=\"q\\\"uote.txt\""))
        assertEquals("x.pdf", FileNames.fromContentDisposition("attachment; filename*=KOI8-R''abc; filename=x.pdf"))
        assertNull(FileNames.fromContentDisposition("inline"))
        assertNull(FileNames.fromContentDisposition(null))
    }

    @Test fun sanitize() {
        assertEquals("a_b_c.txt", FileNames.sanitize("a/b\\c.txt"))
        assertEquals("download", FileNames.sanitize("..."))
        FileNames.sanitize("../../etc/passwd").let { assertTrue(it, !it.contains('/') && !it.startsWith(".")) }
        assertEquals("invoice_fdp.exe", FileNames.sanitize("invoice‮fdp.exe"))
        assertEquals("hidden", FileNames.sanitize(".hidden"))
        val long = "x".repeat(300) + ".pdf"
        val s = FileNames.sanitize(long)
        assertEquals(120, s.length)
        assertEquals("pdf", FileNames.extensionOf(s))
    }

    @Test fun resolve() {
        assertEquals("report.pdf", FileNames.resolve("https://e.com/dl?id=1", "attachment; filename=report", "application/pdf") { ext[it] })
        assertEquals("photo.png", FileNames.resolve("https://e.com/img/photo.png?x=1", null, null) { ext[it] })
        assertEquals("my file.png", FileNames.resolve("https://e.com/my%20file", null, "image/png") { ext[it] })
        assertEquals("download", FileNames.resolve("https://e.com/", null, "application/octet-stream") { ext[it] })
    }

    @Test fun segments() {
        val p = SegmentPlanner.plan(10L shl 20, 8)
        assertEquals(8, p.size)
        assertEquals(0L, p.first().start)
        assertEquals((10L shl 20) - 1, p.last().end)
        assertEquals(10L shl 20, p.sumOf { it.length })
        for (i in 1 until p.size) assertEquals(p[i - 1].end + 1, p[i].start)
        assertEquals(1, SegmentPlanner.plan(500, 16).size)
        assertEquals(3, SegmentPlanner.plan(3L shl 20, 16).size)
        assertEquals(16, SegmentPlanner.plan(1L shl 40, 99).size)
        val enc = Segment.encode(listOf(Segment(0, 9, 4), Segment(10, 19, 10)))
        assertEquals("0-9:4;10-19:10", enc)
        assertEquals(enc, Segment.encode(Segment.decode(enc)!!))
        assertNull(Segment.decode("0-9:40"))
        assertNull(Segment.decode("garbage"))
    }
}
