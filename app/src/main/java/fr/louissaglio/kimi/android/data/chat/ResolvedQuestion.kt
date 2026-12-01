package fr.louissaglio.kimi.android.data.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * A resolved `AskUserQuestion` call, rebuilt from the tool row's input and output
 * (docs/server-api.md → Questions). The tool's arguments carry no ids and no
 * `allow_other`; answers map to options by label, and what matches none is the free text.
 */
data class ResolvedQuestion(
    val toolCallId: String,
    val items: List<Item>,
    /** Null when answered. */
    val note: String? = null,
) {
    data class Item(
        val header: String,
        val text: String,
        val options: List<Option>,
        val multiSelect: Boolean,
        val selectedLabels: List<String>,
        /** Null when the whole answer matched options. */
        val otherText: String?,
    )

    data class Option(val label: String, val description: String?)

    val dismissed: Boolean get() = note != null
}

/** Feeds the live `QuestionCard` in read-only mode; the synthesized ids follow the
 * server's `q_<i>` / `opt_<i>_<o>` convention. */
data class ResolvedQuestionCardModel(
    val question: PendingQuestion,
    val selections: Map<String, Set<String>>,
    val otherTexts: Map<String, String>,
)

fun ResolvedQuestion.asCardModel(): ResolvedQuestionCardModel {
    val question = PendingQuestion(
        questionId = toolCallId,
        toolCallId = toolCallId,
        items = items.mapIndexed { i, item ->
            PendingQuestion.Item(
                id = "q_$i",
                header = item.header,
                text = item.text,
                options = item.options.mapIndexed { o, option ->
                    PendingQuestion.Option("opt_${i}_$o", option.label, option.description)
                },
                allowOther = item.otherText != null,
                multiSelect = item.multiSelect,
            )
        },
    )
    val selections = items.mapIndexedNotNull { i, item ->
        item.selectedLabels.takeIf { it.isNotEmpty() }?.let { labels ->
            val ids = labels.mapNotNull { label ->
                item.options.indexOfFirst { it.label == label }
                    .takeIf { it >= 0 }
                    ?.let { "opt_${i}_$it" }
            }
            if (ids.isEmpty()) null else "q_$i" to ids.toSet()
        }
    }.toMap()
    val otherTexts = items.mapIndexedNotNull { i, item ->
        item.otherText?.let { "q_$i" to it }
    }.toMap()
    return ResolvedQuestionCardModel(question, selections, otherTexts)
}

object ResolvedQuestionParser {

    private val json = Json { ignoreUnknownKeys = true }

    /** Null on any other shape, such as a plain-text or error output. */
    fun parse(toolCallId: String, input: String, output: String): ResolvedQuestion? {
        val inputObject = runCatching { json.parseToJsonElement(input).jsonObject }.getOrNull() ?: return null
        val questions = (inputObject["questions"] as? JsonArray) ?: return null
        val outputObject = runCatching { json.parseToJsonElement(output).jsonObject }.getOrNull() ?: return null
        val answers = outputObject["answers"] as? JsonObject ?: return null
        val note = outputObject["note"]?.jsonPrimitive?.contentOrNull

        val items = questions.map { element ->
            val q = (element as? JsonObject) ?: return null
            val text = q["question"]?.jsonPrimitive?.contentOrNull ?: return null
            val header = q["header"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val multiSelect = q["multi_select"]?.jsonPrimitive?.contentOrNull == "true"
            val options = (q["options"] as? JsonArray)?.map { optionElement ->
                val option = (optionElement as? JsonObject) ?: return null
                ResolvedQuestion.Option(
                    label = option["label"]?.jsonPrimitive?.contentOrNull ?: return null,
                    description = option["description"]?.jsonPrimitive?.contentOrNull,
                )
            } ?: return null
            val value = answers[text]?.jsonPrimitive?.contentOrNull
                ?: answers["q_${questions.indexOf(element)}"]?.jsonPrimitive?.contentOrNull
            if (multiSelect) {
                // The server flattens a multi answer to labels joined with ", ", the free
                // text appended the same way.
                val segments = value?.split(", ")?.filter { it.isNotEmpty() }.orEmpty()
                val (matched, unmatched) = segments.partition { s -> options.any { it.label == s } }
                ResolvedQuestion.Item(
                    header = header,
                    text = text,
                    options = options,
                    multiSelect = true,
                    selectedLabels = matched,
                    otherText = unmatched.takeIf { it.isNotEmpty() }?.joinToString(", "),
                )
            } else {
                val selectedLabel = value?.takeIf { v -> options.any { it.label == v } }
                ResolvedQuestion.Item(
                    header = header,
                    text = text,
                    options = options,
                    multiSelect = false,
                    selectedLabels = listOfNotNull(selectedLabel),
                    otherText = value?.takeIf { selectedLabel == null },
                )
            }
        }
        return ResolvedQuestion(toolCallId, items, note)
    }
}
