package fr.louissaglio.kimi.android.data.chat

/** Read-only: docs/server-api.md → Todos. */
data class Todo(val title: String, val status: Status) {
    enum class Status { Pending, InProgress, Done }
}

/** Calls of this tool render no timeline row: the todo widget replaces them. */
const val TODO_LIST_TOOL_NAME = "TodoList"

/** An unknown status reads as Pending: the server's set may grow. An empty list clears
 * the widget. */
internal fun TodoFrame.toTodos(): List<Todo> = items.mapNotNull { item ->
    val title = item.title?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
    val status = when (item.status) {
        "done" -> Todo.Status.Done
        "in_progress" -> Todo.Status.InProgress
        else -> Todo.Status.Pending
    }
    Todo(title, status)
}
