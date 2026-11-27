package io.github.asanaim.shunno.core.download

import java.util.concurrent.atomic.AtomicLong

/** Inclusive byte range [start, end] of a download and the bytes of it already written. */
class Segment(val start: Long, val end: Long, done: Long = 0) {
    init {
        require(start >= 0 && end >= start - 1) { "bad segment $start-$end" }
        require(done in 0..length) { "bad done $done" }
    }

    val length: Long get() = end - start + 1
    private val written = AtomicLong(done)
    val done: Long get() = written.get()
    val complete: Boolean get() = done >= length
    val nextOffset: Long get() = start + done

    fun advance(bytes: Long) {
        written.addAndGet(bytes)
    }

    fun reset() = written.set(0)

    override fun toString(): String = "$start-$end:$done"

    companion object {
        /** `start-end:done;start-end:done`. Returns null on any malformed entry. */
        fun decode(s: String): List<Segment>? {
            if (s.isBlank()) return null
            return try {
                s.split(';').map { part ->
                    val (range, done) = part.split(':')
                    val (a, b) = range.split('-')
                    Segment(a.toLong(), b.toLong(), done.toLong())
                }
            } catch (_: RuntimeException) {
                null
            }
        }

        fun encode(segments: List<Segment>): String = segments.joinToString(";")
    }
}

object SegmentPlanner {
    const val MIN_SEGMENT_BYTES: Long = 1L shl 20 // 1 MiB
    const val MAX_CONNECTIONS = 16

    /** Splits [size] bytes into at most [connections] near equal segments of at least 1 MiB. */
    fun plan(size: Long, connections: Int, minSegment: Long = MIN_SEGMENT_BYTES): List<Segment> {
        require(size > 0) { "size must be positive" }
        val maxBySize = maxOf(1L, size / minSegment)
        val n = minOf(connections.coerceIn(1, MAX_CONNECTIONS).toLong(), maxBySize).toInt()
        val base = size / n
        return List(n) { i ->
            val start = i * base
            val end = if (i == n - 1) size - 1 else start + base - 1
            Segment(start, end)
        }
    }
}
