package fr.louissaglio.kimi.android.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.louissaglio.kimi.android.data.chat.FileChange
import fr.louissaglio.kimi.android.ui.common.EmptyState
import fr.louissaglio.kimi.android.ui.common.ErrorState
import fr.louissaglio.kimi.android.ui.common.LoadingState
import fr.louissaglio.kimi.android.ui.theme.diffColors
import fr.louissaglio.kimi.android.ui.theme.successColor

@Composable
fun TurnChangesRoute(
    onNavigateBack: () -> Unit,
    onOpenFile: (FileChange) -> Unit = {},
    viewModel: TurnChangesViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    TurnChangesScreen(uiState, onNavigateBack, onRetry = viewModel::onRetry, onOpenFile = onOpenFile)
}

/** A turn with `recorded: false` shows the empty state too. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TurnChangesScreen(
    uiState: TurnChangesViewModel.UiState,
    onNavigateBack: () -> Unit,
    onRetry: () -> Unit = {},
    onOpenFile: (FileChange) -> Unit = {},
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(text = "Files changed", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            text = "Turn ${uiState.turnNumber}",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(
            Modifier.fillMaxSize().padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            val changes = uiState.changes
            when {
                uiState.error != null -> ErrorState(uiState.error, onRetry)
                changes == null -> LoadingState()
                changes.isEmpty() -> EmptyState("No file changes recorded for this turn")
                else -> LazyColumn(
                    modifier = Modifier.widthIn(max = 840.dp).fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 8.dp),
                ) {
                    items(changes, key = FileChange::path) { change ->
                        FileChangeRow(change, onOpenFile)
                    }
                }
            }
        }
    }
}

@Composable
private fun FileChangeRow(change: FileChange, onOpenFile: (FileChange) -> Unit) {
    val note = when {
        change.binary && change.oversize -> "Binary file · Oversize file"
        change.binary -> "Binary file"
        change.oversize -> "Oversize file"
        else -> null
    }
    Column(
        Modifier
            .fillMaxWidth()
            // Binary/oversize rows have no comparable content: no tap.
            .then(if (note == null) Modifier.clickable { onOpenFile(change) } else Modifier)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = change.path.substringAfterLast('/'),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            StatusBadge(change.status)
            if (note != null) {
                Text(
                    text = note,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    text = "+${change.additions}",
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.successColor,
                )
                Text(
                    text = "−${change.deletions}",
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        val parent = change.path.substringBeforeLast('/', missingDelimiterValue = "")
        if (parent.isNotBlank()) {
            Text(
                text = parent,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun StatusBadge(status: FileChange.Status) {
    val (container, content, label) = when (status) {
        FileChange.Status.Added ->
            Triple(MaterialTheme.diffColors.addedContainer, MaterialTheme.diffColors.addedContent, "added")
        FileChange.Status.Deleted ->
            Triple(MaterialTheme.diffColors.removedContainer, MaterialTheme.diffColors.removedContent, "deleted")
        FileChange.Status.Modified ->
            Triple(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, "modified")
        FileChange.Status.Other ->
            Triple(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, "changed")
    }
    Surface(color = container, shape = MaterialTheme.shapes.small) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelMedium,
            color = content,
        )
    }
}
