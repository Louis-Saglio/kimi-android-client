package fr.louissaglio.kimi.android.data.chat

import com.github.difflib.DiffUtils

/** The counts come from the patch's deltas, never from raw line splits, so an unchanged
 * trailing newline cannot inflate them. */
object EditDiffs {

    const val COLLAPSE_THRESHOLD = 4

    sealed interface Row {
        data class Added(val text: String) : Row
        data class Removed(val text: String) : Row
        data class Context(val text: String) : Row
        data class Collapsed(val count: Int, val lines: List<String>) : Row
    }

    data class Model(
        val rows: List<Row>,
        val addedCount: Int,
        val removedCount: Int,
    ) {
        val hasChanges: Boolean get() = addedCount > 0 || removedCount > 0
    }

    fun of(oldString: String, newString: String): Model {
        val oldLines = linesOf(oldString)
        val patch = DiffUtils.diff(oldLines, linesOf(newString))
        val rows = mutableListOf<Row>()
        val context = mutableListOf<String>()
        var addedCount = 0
        var removedCount = 0
        // The default diff overload yields only the changes: the unchanged runs are the
        // gaps between deltas.
        var cursor = 0

        fun flushContext() {
            if (context.size >= COLLAPSE_THRESHOLD) {
                rows += Row.Collapsed(context.size, context.toList())
            } else {
                context.forEach { rows += Row.Context(it) }
            }
            context.clear()
        }

        for (delta in patch.deltas) {
            while (cursor < delta.source.position) context += oldLines[cursor++]
            flushContext()
            removedCount += delta.source.size()
            addedCount += delta.target.size()
            delta.source.lines.forEach { rows += Row.Removed(it) }
            delta.target.lines.forEach { rows += Row.Added(it) }
            cursor = delta.source.position + delta.source.size()
        }
        while (cursor < oldLines.size) context += oldLines[cursor++]
        flushContext()
        return Model(rows, addedCount, removedCount)
    }

    /** `"".lines()` is `[""]`, which would diff as a change instead of a pure addition. */
    private fun linesOf(text: String): List<String> = if (text.isEmpty()) emptyList() else text.lines()
}
