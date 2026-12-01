package fr.louissaglio.kimi.android.ui.chat

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.louissaglio.kimi.android.data.chat.ReadOutputs
import fr.louissaglio.kimi.android.data.chat.ToolPayload
import fr.louissaglio.kimi.android.ui.common.EmptyState

/** A static snapshot, hence no ViewModel. A Read shows the call's output, not the file:
 * the server's output already carries the line-number prefixes. A null [entry] means
 * process death lost the staged entry. */
@Composable
fun FileContentRoute(
    toolCallId: String,
    entry: ToolContentStore.Entry?,
    onNavigateBack: () -> Unit,
) {
    when (val payload = entry?.payload) {
        is ToolPayload.Write ->
            FileContentScreen(payload.path, payload.content, onNavigateBack = onNavigateBack)
        is ToolPayload.Read ->
            if (entry.output.isBlank()) {
                FileContentScaffold(payload.path.substringAfterLast('/'), payload.path, onNavigateBack) {
                    EmptyState("Call still running — no content yet")
                }
            } else {
                val lifted = ReadOutputs.of(entry.output)
                FileContentScreen(payload.path, lifted.content, lifted.caption, onNavigateBack)
            }
        // A non-file payload staged under the id is equally a miss.
        else -> FileContentScaffold(toolCallId, path = null, onNavigateBack = onNavigateBack) {
            MissingContentState(onNavigateBack)
        }
    }
}

@Composable
fun FileContentScreen(
    path: String,
    content: String,
    caption: String? = null,
    onNavigateBack: () -> Unit,
) {
    FileContentScaffold(path.substringAfterLast('/'), path, onNavigateBack) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier.widthIn(max = 840.dp).fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (caption != null) {
                    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
                        Text(
                            text = caption,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
                SelectableCodeBlock(content, Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
}

@Composable
internal fun SelectableCodeBlock(content: String, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.small,
        modifier = modifier,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            SelectionContainer {
                Text(
                    text = content,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    softWrap = false,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FileContentScaffold(
    title: String,
    path: String?,
    onNavigateBack: () -> Unit,
    body: @Composable () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (path != null) {
                            Text(
                                text = path,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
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
        Box(Modifier.fillMaxSize().padding(innerPadding)) {
            body()
        }
    }
}

/** No retry: only re-tapping the chat row re-stages the entry. */
@Composable
private fun MissingContentState(onNavigateBack: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text(
            text = "This file content is no longer available — reopen it from the chat.",
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyLarge,
        )
        Button(onClick = onNavigateBack) {
            Text("Back")
        }
    }
}
