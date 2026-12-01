package fr.louissaglio.kimi.android.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import fr.louissaglio.kimi.android.data.chat.Todo

/** A null [onOpenJob] or [onCancelJob] hides that action. */
@Composable
internal fun TodoJobsDock(
    todos: List<Todo>?,
    jobs: List<Job>,
    items: List<ChatItem>?,
    onOpenSubagent: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenJob: ((String) -> Unit)? = null,
    onCancelJob: ((String) -> Unit)? = null,
) {
    var showTodos by rememberSaveable { mutableStateOf(false) }
    var showJobs by rememberSaveable { mutableStateOf(false) }
    // Terminal jobs keep the pill visible: the sheet is the job history and the pill
    // its only entry point.
    val todosVisible = !todos.isNullOrEmpty()
    val jobsVisible = jobs.isNotEmpty()
    AnimatedVisibility(
        visible = todosVisible || jobsVisible,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (todosVisible) {
                TodosSummaryRow(
                    todos = todos.orEmpty(),
                    onClick = { showTodos = true },
                )
            }
            if (jobsVisible) {
                JobsSummaryRow(
                    jobs = jobs,
                    onClick = { showJobs = true },
                )
            }
        }
    }
    // Without this reset the next non-empty list would reopen the sheet with no tap.
    LaunchedEffect(todos.isNullOrEmpty()) {
        if (todos.isNullOrEmpty()) showTodos = false
    }
    if (showTodos && !todos.isNullOrEmpty()) {
        TodosSheet(todos = todos, onDismiss = { showTodos = false })
    }
    if (showJobs && jobs.isNotEmpty()) {
        JobsSheet(
            jobs = jobs,
            onCancel = onCancelJob,
            onOpenSubagent = { job ->
                // A job healed from the transcript has no agentId; the spawning
                // `Agent` row links its task id to the sub-agent.
                val agentId = job.agentId ?: subagentIdForTask(items, job.taskId)
                if (agentId != null) {
                    showJobs = false
                    onOpenSubagent(agentId)
                }
            },
            onOpenJob = onOpenJob?.let { openJob ->
                { taskId ->
                    showJobs = false
                    openJob(taskId)
                }
            },
            onDismiss = { showJobs = false },
        )
    }
}
