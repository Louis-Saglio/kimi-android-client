package fr.louissaglio.kimi.android.ui.chat

import fr.louissaglio.kimi.android.data.chat.ChatRepository
import fr.louissaglio.kimi.android.data.chat.TaskControl
import fr.louissaglio.kimi.android.data.chat.TaskOutcome
import fr.louissaglio.kimi.android.data.chat.TaskState
import fr.louissaglio.kimi.android.data.toUserMessage
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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

    /** The main agent's tasks, in first-seen order. A sub-agent page link survives a
     * later state that omits it. */
    fun onTasks(tasks: Collection<TaskState>) {
        val fresh = tasks.mapNotNull { it.toBackgroundJob() }
        updateState { current ->
            val links = current.jobs.associate { it.taskId to it.agentId }
            current.copy(jobs = fresh.map { job -> job.copy(agentId = job.agentId ?: links[job.taskId]) })
        }
    }

    /** No optimistic flip: the job turns Cancelled when its ended state arrives. */
    fun cancel(taskId: String) {
        val job = state().jobs.firstOrNull { it.taskId == taskId } ?: return
        if (!job.isRunning) return
        scope().launch {
            chatRepository.sendTaskControl(sessionId, TaskControl.Stop, taskId)
                .onFailure { error -> sendEffect(ChatViewModel.Effect.JobCancelFailed(error.toUserMessage())) }
        }
    }

    /** Stops the jobs of [taskIds] still running, all at once, and reports their failures
     * in one effect. The running turn is left alone. */
    fun cancelAll(taskIds: Collection<String>) {
        val running = state().jobs.filter { it.isRunning && it.taskId in taskIds }
        if (running.isEmpty()) return
        scope().launch {
            val failed = running
                .map { job -> async { chatRepository.sendTaskControl(sessionId, TaskControl.Stop, job.taskId) } }
                .awaitAll()
                .count { it.isFailure }
            if (failed > 0) sendEffect(ChatViewModel.Effect.JobsCancelFailed(failed))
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
