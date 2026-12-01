package fr.louissaglio.kimi.android.data.chat

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One row per top-level argument of a tool call, in wire order, with no per-tool
 * knowledge. */
object ToolDetailFields {

    data class Field(val label: String, val value: String)

    fun of(args: JsonObject?): List<Field> {
        if (args.isNullOrEmpty()) return emptyList()
        return args.entries.mapNotNull { (label, element) ->
            when (element) {
                is JsonNull -> null
                is JsonPrimitive -> Field(
                    label,
                    if (element.isString) ToolPreview.oneLine(element.content) else element.content,
                )
                // JsonObject/JsonArray: toString() is the compact (single-line) JSON.
                else -> Field(label, element.toString())
            }
        }
    }
}
