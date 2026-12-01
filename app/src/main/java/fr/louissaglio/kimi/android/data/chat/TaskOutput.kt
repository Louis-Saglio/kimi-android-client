package fr.louissaglio.kimi.android.data.chat

// Offsets in a task's output count UTF-8 bytes, not Kotlin's UTF-16 chars.

/** The first chunk of a watch may be empty, as for a silent command. */
data class TaskOutputChunk(
    val agentId: String,
    val taskId: String,
    val offset: Long,
    val text: String,
)

/**
 * A chunk past [endOffset] opens a new [Segment] so that [render] marks the gap
 * instead of joining across it. Only the last [maxBytes] bytes are kept.
 */
data class TaskOutputTail(
    val segments: List<Segment> = emptyList(),
    val maxBytes: Int = DEFAULT_MAX_BYTES,
) {
    data class Segment(val offset: Long, val text: String, val byteCount: Int = text.utf8Size()) {
        val end: Long get() = offset + byteCount
    }

    /** False once the first chunk arrived, even an empty one. */
    val isEmpty: Boolean get() = segments.isEmpty()

    /** The `since_offset` a re-watch sends. */
    val endOffset: Long? get() = segments.lastOrNull()?.end

    val startOffset: Long? get() = segments.firstOrNull()?.offset

    fun append(chunk: TaskOutputChunk): TaskOutputTail = append(chunk.offset, chunk.text)

    fun append(offset: Long, text: String): TaskOutputTail {
        val bytes = text.encodeToByteArray()
        val last = segments.lastOrNull() ?: return copy(segments = listOf(Segment(offset, text, bytes.size))).trimmed()
        val end = last.end
        if (offset + bytes.size <= end) return this
        val appended = when {
            offset > end -> segments + Segment(offset, text, bytes.size)
            else -> {
                val fresh = if (offset == end) text else bytes.copyOfRange((end - offset).toInt(), bytes.size).decodeToString()
                segments.dropLast(1) + last.copy(text = last.text + fresh, byteCount = last.byteCount + (offset + bytes.size - end).toInt())
            }
        }
        return copy(segments = appended).trimmed()
    }

    private fun trimmed(): TaskOutputTail {
        var excess = segments.sumOf { it.byteCount.toLong() } - maxBytes
        if (excess <= 0) return this
        val kept = ArrayDeque(segments)
        while (excess > 0 && kept.size > 1 && kept.first().byteCount <= excess) {
            excess -= kept.removeFirst().byteCount
        }
        if (excess > 0) {
            val first = kept.removeFirst()
            val bytes = first.text.encodeToByteArray()
            var cut = excess.toInt().coerceAtMost(bytes.size)
            // Skips UTF-8 continuation bytes so the tail starts on a character.
            while (cut < bytes.size && (bytes[cut].toInt() and 0xC0) == 0x80) cut++
            kept.addFirst(Segment(first.offset + cut, bytes.copyOfRange(cut, bytes.size).decodeToString(), bytes.size - cut))
        }
        return copy(segments = kept.toList())
    }

    fun render(): String = buildString {
        var previousEnd: Long? = null
        for (segment in segments) {
            val missing = segment.offset - (previousEnd ?: 0L)
            if (missing > 0) {
                if (isNotEmpty() && last() != '\n') append('\n')
                append(if (previousEnd == null) "[… $missing earlier bytes not shown …]" else "[… $missing bytes missing …]")
                append('\n')
            }
            append(segment.text)
            previousEnd = segment.end
        }
    }

    companion object {
        /** Twice the 32 KiB a watch asks for. */
        const val DEFAULT_MAX_BYTES = 64 * 1024
    }
}

private fun String.utf8Size(): Int = encodeToByteArray().size
