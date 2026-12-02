package fr.louissaglio.kimi.android.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.louissaglio.kimi.android.ui.common.formatElapsed
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.delay

/** Stays visible while the session has any job, even with none running: unlike the web
 * dock, this pill is the only entry to the job history. */
@Composable
internal fun JobsSummaryRow(
    jobs: List<Job>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val finished = jobs.count { !it.isRunning }
    Row(
        modifier = modifier
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "Jobs, $finished of ${jobs.size} finished, tap to view"
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.PlayArrow,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = "Jobs · $finished/${jobs.size}",
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

/** A null [onCancel] makes the sheet read-only, a null [onCancelAll] hides "Stop all"; a
 * null [onOpenJob] leaves bash rows untappable. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun JobsSheet(
    jobs: List<Job>,
    onCancel: ((String) -> Unit)?,
    onOpenSubagent: (Job) -> Unit,
    onOpenJob: ((String) -> Unit)? = null,
    onCancelAll: ((List<String>) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    var confirmStopAll by rememberSaveable { mutableStateOf(false) }
    var now by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            now = Instant.now()
        }
    }
    val runningJobs = jobs.filter { it.isRunning }.sortedBy { it.startedAt }
    val terminalJobs = jobs.filterNot { it.isRunning }.sortedByDescending { it.endedAt ?: it.startedAt }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(bottom = 24.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Jobs · ${runningJobs.size} running",
                    modifier = Modifier
                        .weight(1f)
                        .semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
                // One running job has its row's Stop.
                if (onCancelAll != null && runningJobs.size >= 2) {
                    TextButton(onClick = { confirmStopAll = true }) {
                        Text("Stop all")
                    }
                }
            }
            (runningJobs + terminalJobs).forEach { job ->
                JobRow(
                    job = job,
                    now = now,
                    onCancel = onCancel,
                    onOpenSubagent = onOpenSubagent,
                    onOpenJob = onOpenJob,
                )
            }
        }
    }
    if (confirmStopAll && onCancelAll != null && runningJobs.isNotEmpty()) {
        StopAllDialog(
            count = runningJobs.size,
            onConfirm = {
                confirmStopAll = false
                onCancelAll(runningJobs.map { it.taskId })
            },
            onDismiss = { confirmStopAll = false },
        )
    }
}

@Composable
private fun StopAllDialog(count: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (count == 1) "Stop 1 running job?" else "Stop $count running jobs?") },
        text = { Text("The agent is told they were stopped. A running turn keeps going.") },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("Stop", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun JobRow(
    job: Job,
    now: Instant,
    onCancel: ((String) -> Unit)?,
    onOpenSubagent: (Job) -> Unit,
    onOpenJob: ((String) -> Unit)?,
) {
    val kindLabel = when (job.kind) {
        Job.Kind.Subagent -> "sub-agent"
        Job.Kind.Bash -> "bash"
    }
    val statusLabel = when {
        job.timedOut -> "timed out"
        else -> when (job.status) {
            Job.Status.Running -> "running"
            Job.Status.Completed -> "completed"
            Job.Status.Failed -> "failed"
            Job.Status.Cancelled -> "cancelled"
        }
    }
    val elapsed = job.startedAt?.let { formatElapsed(Duration.between(it, job.endedAt ?: now)) }
    val statusText = when {
        job.timedOut && elapsed != null -> "timed out after $elapsed"
        job.timedOut -> "timed out"
        elapsed != null -> "$statusLabel · $elapsed"
        else -> statusLabel
    }
    val rowDescription = when {
        job.timedOut -> "${job.description}, $kindLabel, $statusText"
        elapsed != null -> "${job.description}, $kindLabel, $statusLabel, elapsed $elapsed"
        else -> "${job.description}, $kindLabel, $statusLabel"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .let {
                when {
                    job.kind == Job.Kind.Subagent ->
                        it.clickable { onOpenSubagent(job) }
                    job.kind == Job.Kind.Bash && onOpenJob != null ->
                        it.clickable { onOpenJob(job.taskId) }
                    else -> it
                }
            }
            .padding(horizontal = 16.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = rowDescription
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = job.description.ifBlank { job.taskId },
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = kindLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (job.timedOut) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (job.isRunning && onCancel != null) {
            IconButton(onClick = { onCancel(job.taskId) }) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Stop ${job.description}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
