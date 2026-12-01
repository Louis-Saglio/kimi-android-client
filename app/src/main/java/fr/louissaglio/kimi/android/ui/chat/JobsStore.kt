package fr.louissaglio.kimi.android.ui.chat

import fr.louissaglio.kimi.android.data.chat.ChatRepository
import fr.louissaglio.kimi.android.data.chat.TaskControl
import fr.louissaglio.kimi.android.data.chat.TaskOutcome
import fr.louissaglio.kimi.android.data.chat.TaskState
import fr.louissaglio.kimi.android.data.toUserMessage
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** [agentId] is null on bash jobs. [timedOut] keeps what [status] collapses into
 * Failed. [startedAt] is null when the server gave none. */
data class Job(
    val taskId: String,
    val kind: Kind,
    val description: String,
    val status: Status,
    val startedAt: Instant?,
    val endedAt: Instant? = null,
    val agentId: String? = null,
    val timedOut: Boolean = false,
) {
    enum class Kind { Subagent, Bash }

    enum class Status { Running, Completed, Failed, Cancelled }

    val isRunning: Boolean get() = status == Status.Running
}

/** Holds no state of its own: it updates [ChatViewModel.UiState.jobs]. Only background
 * tasks are jobs; a foreground task is shown by its tool call. */
internal class JobsStore(
    private val scope: () -> CoroutineScope,
    private val chatRepository: ChatRepository,
    private val sessionId: String,
    private val state: () -> ChatViewModel.UiState,
    private val updateState: ((ChatViewModel.UiState) -> ChatViewModel.UiState) -> Unit,
    private val sendEffect: suspend (ChatViewModel.Effect) -> Unit,
) {

    /** `task.list` holds running tasks only, so it merges rather than replaces. A
     * running job missing from it ended unwatched, and the server never re-sends an
     * ended task: its outcome is unknown, so it is dropped. */
    fun onListed(tasks: List<TaskState>) {
        val listed = tasks.mapNotNull { it.toBackgroundJob() }
        val listedIds = listed.mapTo(HashSet()) { it.taskId }
        updateState { current ->
            val kept = current.jobs.filter { !it.isRunning || it.taskId in listedIds }
            current.copy(jobs = listed.fold(kept, ::upsert))
        }
    }

    fun onUpdated(task: TaskState) {
        val job = task.toBackgroundJob() ?: return
        updateState { current -> current.copy(jobs = upsert(current.jobs, job)) }
    }

    /** No optimistic flip: the job turns Cancelled when the ended state reaches
     * [onUpdated]. */
    fun cancel(taskId: String) {
        val job = state().jobs.firstOrNull { it.taskId == taskId } ?: return
        if (!job.isRunning) return
        scope().launch {
            chatRepository.sendTaskControl(sessionId, TaskControl.Stop, taskId)
                .onFailure { error -> sendEffect(ChatViewModel.Effect.JobCancelFailed(error.toUserMessage())) }
        }
    }

    /** The sub-agent page link survives a later frame that omits it. */
    private fun upsert(jobs: List<Job>, job: Job): List<Job> {
        val index = jobs.indexOfFirst { it.taskId == job.taskId }
        if (index < 0) return jobs + job
        return jobs.mapIndexed { i, existing ->
            if (i == index) job.copy(agentId = job.agentId ?: existing.agentId) else existing
        }
    }
}

/** Null when the task has another UI: an `other`-kind task (e.g. a background question
 * has its card) or a foreground one, rendered by its waiting tool call. */
internal fun TaskState.toBackgroundJob(): Job? {
    val kind = when (kind) {
        TaskState.Kind.Shell -> Job.Kind.Bash
        TaskState.Kind.Subagent -> Job.Kind.Subagent
        TaskState.Kind.Other -> return null
    }
    if (!detached) return null
    return Job(
        taskId = taskId,
        kind = kind,
        description = description,
        status = if (isRunning) Job.Status.Running else outcome.toJobStatus(),
        startedAt = startedAt,
        endedAt = endedAt,
        agentId = childAgentId,
        timedOut = outcome == TaskOutcome.TimedOut,
    )
}

internal fun TaskOutcome?.toJobStatus(): Job.Status = when (this) {
    TaskOutcome.Completed -> Job.Status.Completed
    TaskOutcome.Killed -> Job.Status.Cancelled
    TaskOutcome.Failed, TaskOutcome.TimedOut, TaskOutcome.Lost, null -> Job.Status.Failed
}
