package fr.louissaglio.kimi.android.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.louissaglio.kimi.android.data.sessions.SessionWorktree
import fr.louissaglio.kimi.android.data.sessions.SessionWorktree.Action
import fr.louissaglio.kimi.android.data.sessions.SessionWorktree.SetupFailure
import fr.louissaglio.kimi.android.data.sessions.SessionWorktree.SetupStep

/** Git's output can run long: the card keeps its last lines, where the error is. */
private const val OUTPUT_MAX_LINES = 6

/** While the setup runs, its step and Stop; once it failed or stopped, why, and Retry or
 * Continue in the project folder. Nothing for a setup in any other state. [pending] is
 * the action waiting for its answer, which disables the others. */
@Composable
internal fun WorktreeSetupCard(
    worktree: SessionWorktree,
    pending: Action?,
    onAction: (Action) -> Unit,
) {
    when (worktree.setup) {
        SessionWorktree.Setup.Running -> RunningSetupRow(worktree.step, pending, onAction)
        SessionWorktree.Setup.Failed, SessionWorktree.Setup.Stopped -> HaltedSetupCard(worktree, pending, onAction)
        else -> Unit
    }
}

@Composable
private fun RunningSetupRow(step: SetupStep?, pending: Action?, onAction: (Action) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(
                text = step?.let(::runningLabel) ?: "Setting up the worktree…",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = { onAction(Action.Cancel) }, enabled = pending == null) {
                Text(if (pending == Action.Cancel) "Stopping…" else "Stop setup")
            }
        }
    }
}

@Composable
private fun HaltedSetupCard(worktree: SessionWorktree, pending: Action?, onAction: (Action) -> Unit) {
    val failed = worktree.setup == SessionWorktree.Setup.Failed
    val failure = worktree.failure.takeIf { failed }
    val step = worktree.step
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (failed) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        ),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = if (failed) failureTitle(failure?.kind) else "The worktree setup was stopped",
                style = MaterialTheme.typography.titleSmall,
            )
            failure?.let(::failureDetail)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            step?.let {
                Text(
                    text = "${if (failed) "Failed" else "Stopped"} at: ${stepLabel(it)}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            step?.output?.let { output ->
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest, shape = MaterialTheme.shapes.extraSmall) {
                    Text(
                        text = output.trimEnd().lines().takeLast(OUTPUT_MAX_LINES).joinToString("\n"),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    )
                }
            }
            if (worktree.waitingPrompt != null) {
                Text(
                    text = "Your message waits until you retry or continue in the project folder.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.Center,
            ) {
                TextButton(onClick = { onAction(Action.UseLocal) }, enabled = pending == null) {
                    Text("Continue in the project folder")
                }
                FilledTonalButton(onClick = { onAction(Action.Retry) }, enabled = pending == null) {
                    Text(if (pending == Action.Retry) "Retrying…" else "Retry")
                }
            }
        }
    }
}

private fun failureTitle(kind: SetupFailure.Kind?): String = when (kind) {
    SetupFailure.Kind.FetchFailed -> "The remote could not be fetched"
    SetupFailure.Kind.FetchTimeout -> "Fetching the remote timed out"
    SetupFailure.Kind.Conflict -> "Local changes conflict with the source branch"
    SetupFailure.Kind.DiskFull -> "Not enough disk space for the worktree"
    SetupFailure.Kind.CreateFailed, SetupFailure.Kind.Unknown, null -> "The worktree could not be created"
}

private fun failureDetail(failure: SetupFailure): String? = when (failure.kind) {
    SetupFailure.Kind.FetchFailed -> failure.remoteRef?.let { "Could not fetch $it." }
    SetupFailure.Kind.FetchTimeout -> failure.timeoutSeconds?.let { "The fetch did not finish within $it seconds." }
    SetupFailure.Kind.Conflict -> failure.conflictFiles.takeIf { it.isNotEmpty() }?.let { "Conflicting files: ${it.joinToString(", ")}" }
    SetupFailure.Kind.DiskFull -> "Remove worktrees you no longer need, then retry."
    SetupFailure.Kind.CreateFailed, SetupFailure.Kind.Unknown -> null
}

private fun stepLabel(step: SetupStep): String = when (step.kind) {
    SetupStep.Kind.Prune -> "clean up a stale worktree record"
    SetupStep.Kind.Fetch -> step.ref?.let { "fetch $it" } ?: "fetch the remote"
    SetupStep.Kind.Create -> step.ref?.let { "create the worktree from $it" } ?: "create the worktree"
    SetupStep.Kind.Changes -> "include the local uncommitted changes"
    SetupStep.Kind.Include -> "copy the files .worktreeinclude lists"
    SetupStep.Kind.Unknown -> "an unknown step"
}

private fun runningLabel(step: SetupStep): String = when (step.kind) {
    SetupStep.Kind.Prune -> "Cleaning up a stale worktree record…"
    SetupStep.Kind.Fetch -> step.ref?.let { "Fetching $it…" } ?: "Fetching the remote…"
    SetupStep.Kind.Create -> step.ref?.let { "Creating the worktree from $it…" } ?: "Creating the worktree…"
    SetupStep.Kind.Changes -> "Including the local uncommitted changes…"
    SetupStep.Kind.Include -> "Copying the files .worktreeinclude lists…"
    SetupStep.Kind.Unknown -> "Setting up the worktree…"
}
