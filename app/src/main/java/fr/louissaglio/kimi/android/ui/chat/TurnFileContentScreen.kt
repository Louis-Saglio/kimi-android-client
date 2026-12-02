package fr.louissaglio.kimi.android.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.louissaglio.kimi.android.ui.common.EmptyState
import fr.louissaglio.kimi.android.ui.common.ErrorState
import fr.louissaglio.kimi.android.ui.common.LoadingState

@Composable
fun TurnFileContentRoute(
    onNavigateBack: () -> Unit,
    viewModel: TurnFileContentViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    TurnFileContentScreen(
        uiState,
        onNavigateBack,
        onTabSelected = viewModel::onTabSelected,
        onRetry = viewModel::onRetry,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TurnFileContentScreen(
    uiState: TurnFileContentViewModel.UiState,
    onNavigateBack: () -> Unit,
    onTabSelected: (TurnFileContentViewModel.Tab) -> Unit = {},
    onRetry: (TurnFileContentViewModel.Tab) -> Unit = {},
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = uiState.path.substringAfterLast('/'),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = uiState.path,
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
            Column(
                modifier = Modifier.widthIn(max = 840.dp).fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val tabs = TurnFileContentViewModel.Tab.entries
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    tabs.forEachIndexed { index, tab ->
                        SegmentedButton(
                            selected = tab == uiState.tab,
                            onClick = { onTabSelected(tab) },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = tabs.size),
                            // No check glyph: the highlight alone marks the selection.
                            icon = {},
                        ) {
                            Text(tab.label)
                        }
                    }
                }
                val tab = uiState.tab
                val side = when (tab) {
                    TurnFileContentViewModel.Tab.Before -> uiState.before
                    TurnFileContentViewModel.Tab.After -> uiState.after
                }
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    when {
                        side.error != null -> ErrorState(side.error, onRetry = { onRetry(tab) })
                        !side.resolved -> LoadingState()
                        side.snapshot == null -> EmptyState(
                            when (tab) {
                                TurnFileContentViewModel.Tab.Before -> "File did not exist yet"
                                TurnFileContentViewModel.Tab.After -> "File deleted"
                            },
                        )
                        side.snapshot.binary -> EmptyState("Binary file")
                        else -> SelectableCodeBlock(side.snapshot.content.orEmpty(), Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
}
