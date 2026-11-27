package io.github.asanaim.shunno.core.media

import io.github.asanaim.shunno.core.Hosts
import java.io.IOException
import java.net.URI

/**
 * HLS playlist parsing (RFC 8216 subset used by video sites): master playlists with separate audio
 * renditions, media playlists with byte ranges, fMP4 init sections and AES-128 keys.
 * DRM (SAMPLE-AES, FairPlay, Widevine) is detected and refused: it cannot be saved legally or technically.
 */
object Hls {
    class DrmException(message: String) : IOException(message)

    data class Variant(val uri: String, val bandwidth: Long, val width: Int, val height: Int, val codecs: String, val audioGroup: String?)
    data class Rendition(val groupId: String, val uri: String, val name: String, val isDefault: Boolean)
    data class Master(val variants: List<Variant>, val audio: List<Rendition>) {
        /** The audio playlist a variant needs (null when its audio is inside the video segments). */
        fun audioFor(v: Variant): String? = v.audioGroup?.let { g ->
            audio.filter { it.groupId == g }.let { list -> (list.firstOrNull { it.isDefault } ?: list.firstOrNull())?.uri }
        }
    }

    data class Key(val url: String, val iv: ByteArray?)
    data class Segment(val url: String, val range: LongRange?, val key: Key?, val seq: Long, val isInit: Boolean)

    fun isMaster(text: String) = text.contains("#EXT-X-STREAM-INF")

    fun parseMaster(base: String, text: String): Master {
        val lines = text.lines().map { it.trim() }
        val variants = ArrayList<Variant>()
        val audio = ArrayList<Rendition>()
        for ((i, l) in lines.withIndex()) {
            when {
                l.startsWith("#EXT-X-MEDIA:") && attr(l, "TYPE") == "AUDIO" -> {
                    val uri = attr(l, "URI") ?: continue // audio muxed into the variants
                    audio += Rendition(attr(l, "GROUP-ID").orEmpty(), resolve(base, uri), attr(l, "NAME").orEmpty(), attr(l, "DEFAULT") == "YES")
                }
                l.startsWith("#EXT-X-STREAM-INF") -> {
                    val next = lines.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: continue
                    val res = attr(l, "RESOLUTION")
                    variants += Variant(
                        uri = resolve(base, next),
                        bandwidth = attr(l, "BANDWIDTH")?.toLongOrNull() ?: 0,
                        width = res?.substringBefore('x')?.toIntOrNull() ?: 0,
                        height = res?.substringAfter('x', "")?.toIntOrNull() ?: 0,
                        codecs = attr(l, "CODECS").orEmpty(),
                        audioGroup = attr(l, "AUDIO"),
                    )
                }
            }
        }
        return Master(variants, audio)
    }

    /** Highest variant at or below [maxHeight] (all when null); bandwidth breaks ties. */
    fun pick(m: Master, maxHeight: Int?): Variant? {
        val fit = m.variants.filter { maxHeight == null || it.height == 0 || it.height <= maxHeight }
        // Nothing small enough: the smallest variant is the closest to what was asked.
        return fit.maxWithOrNull(compareBy({ it.height }, { it.bandwidth })) ?: m.variants.minWithOrNull(compareBy({ it.height }, { it.bandwidth }))
    }

    fun parseMedia(base: String, text: String): List<Segment> {
        val out = ArrayList<Segment>()
        var key: Key? = null
        var seq = Regex("#EXT-X-MEDIA-SEQUENCE:(\\d+)").find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0
        var range: LongRange? = null
        var lastEnd = 0L
        for (raw in text.lines()) {
            val l = raw.trim()
            when {
                l.startsWith("#EXT-X-KEY:") || l.startsWith("#EXT-X-SESSION-KEY:") -> {
                    val method = attr(l, "METHOD")
                    key = when (method) {
                        "NONE", null -> null
                        "AES-128" -> if (attr(l, "KEYFORMAT").let { it == null || it == "identity" }) {
                            Key(resolve(base, attr(l, "URI") ?: throw IOException("HLS key without URI")), attr(l, "IV")?.let(::hex))
                        } else throw DrmException(DRM_MESSAGE)
                        else -> throw DrmException(DRM_MESSAGE)
                    }
                }
                l.startsWith("#EXT-X-MAP:") -> {
                    val r = attr(l, "BYTERANGE")?.let { parseRange(it, 0) }
                    out.add(Segment(resolve(base, attr(l, "URI") ?: continue), r, null, -1, true))
                }
                l.startsWith("#EXT-X-BYTERANGE:") -> range = parseRange(l.substringAfter(':'), lastEnd)
                l.isEmpty() || l.startsWith("#") -> Unit
                else -> {
                    out.add(Segment(resolve(base, l), range, key, seq, false))
                    range?.let { lastEnd = it.last + 1 }
                    range = null
                    seq++
                }
            }
        }
        if (out.size > 20000) throw IOException("Playlist too long")
        return out
    }

    const val DRM_MESSAGE = "This video is DRM protected (encrypted for the site's own player). It cannot be downloaded."

    /** Preferred height carried in a task URL fragment, e.g. `master.m3u8?x#shunno-h=720`. */
    fun preferredHeight(url: String): Int? = url.substringAfter("#shunno-h=", "").toIntOrNull()

    fun withHeight(url: String, h: Int?) = url.substringBefore("#shunno-h=") + (h?.let { "#shunno-h=$it" } ?: "")

    private fun parseRange(spec: String, defaultStart: Long): LongRange? {
        val len = spec.substringBefore('@').trim().toLongOrNull() ?: return null
        val start = spec.substringAfter('@', "").trim().toLongOrNull() ?: defaultStart
        return start until start + len
    }

    fun attr(line: String, name: String): String? =
        Regex("(?:^|[:,])$name=(\"([^\"]*)\"|[^,]*)").find(line)?.let { m -> if (m.groupValues[1].startsWith("\"")) m.groupValues[2] else m.groupValues[1] }?.ifEmpty { null }

    private fun hex(s: String): ByteArray? {
        val h = s.removePrefix("0x").removePrefix("0X")
        if (h.length != 32) return null
        return ByteArray(16) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    fun resolve(base: String, ref: String): String {
        val r = runCatching { URI(base.substringBefore('#')).resolve(ref.trim()).toString() }.getOrNull()
        if (r == null || !Hosts.isHttpUrl(r)) throw IOException("Unsupported address in playlist")
        return r
    }
}
