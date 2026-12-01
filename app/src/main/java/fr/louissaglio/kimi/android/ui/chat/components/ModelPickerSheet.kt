package fr.louissaglio.kimi.android.ui.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.louissaglio.kimi.android.data.chat.ServerModel
import fr.louissaglio.kimi.android.ui.common.formatTokenCount
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** A tap keeps the sheet open, so model and effort can be set in one visit. Settings
 * reuses the sheet to edit the server default: it passes that default as
 * [currentModelId] and a null [serverDefaultModel], so no "Default" badge shows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModelPickerSheet(
    availableModels: List<ServerModel>,
    /** The session's choice, else the server default. */
    currentModelId: String?,
    serverDefaultModel: String?,
    supportedEfforts: List<String>,
    selectedEffort: String?,
    defaultEffort: String?,
    /** Already gated by the caller (managed provider only). */
    effortDescription: String? = null,
    onModelSelected: (String) -> Unit,
    onEffortSelected: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var upgradeGuide by remember { mutableStateOf<ServerModel?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(bottom = 24.dp)) {
            val collidingNames = availableModels.groupingBy { it.displayName }.eachCount()
            // groupBy keeps encounter order: providers and their models stay server-ordered.
            val groups = availableModels.groupBy { it.provider }
            var expandedProviders by rememberSaveable {
                mutableStateOf(listOfNotNull(groups.keys.firstOrNull { provider ->
                    groups[provider].orEmpty().any { it.model == currentModelId }
                } ?: groups.keys.firstOrNull { provider ->
                    groups[provider].orEmpty().any { it.model == serverDefaultModel }
                } ?: groups.keys.firstOrNull()))
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                groups.forEach { (provider, models) ->
                    val expanded = provider in expandedProviders
                    ProviderGroupHeader(
                        provider = provider,
                        expanded = expanded,
                        onToggle = {
                            expandedProviders =
                                if (expanded) expandedProviders - provider else expandedProviders + provider
                        },
                    )
                    if (expanded) {
                        models.forEach { model ->
                            val upgrade = model.upgrade
                            SheetCheckRow(
                                title = model.displayName.ifBlank { model.model },
                                subtitle = buildString {
                                    append(formatContextSize(model.maxContextSize))
                                    if ((collidingNames[model.displayName] ?: 0) > 1) append(" · ${model.model}")
                                    if (upgrade != null) {
                                        append(" · Upgrade to ${upgrade.model}")
                                        upgrade.retirementAt?.let { append(" · retires ${formatRetirement(it)}") }
                                    }
                                },
                                badge = listOfNotNull(
                                    "Default".takeIf { model.model == serverDefaultModel },
                                    "Upgrade".takeIf { upgrade != null },
                                ).joinToString(" · ").ifEmpty { null },
                                checked = model.model == currentModelId,
                                onClick = { onModelSelected(model.model) },
                            )
                            if (upgrade != null) {
                                // Outside the check row: opening the guide never selects
                                // the model.
                                TextButton(
                                    onClick = { upgradeGuide = model },
                                    modifier = Modifier.padding(start = 16.dp),
                                ) {
                                    Text("Guide")
                                }
                            }
                        }
                    }
                }
            }
            if (supportedEfforts.isNotEmpty()) {
                HorizontalDivider()
                ThinkingEffortRow(
                    supportedEfforts = supportedEfforts,
                    effectiveEffort = selectedEffort ?: defaultEffort,
                    onEffortSelected = onEffortSelected,
                )
                if (effortDescription != null) {
                    Text(
                        text = effortDescription,
                        modifier = Modifier.padding(horizontal = 16.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    upgradeGuide?.let { model ->
        model.upgrade?.let { upgrade ->
            InfoDialog(title = "Upgrade to ${upgrade.model}", onDismiss = { upgradeGuide = null }) {
                MarkdownBody(upgrade.migrationMarkdown)
            }
        }
    }
}

@Composable
private fun ProviderGroupHeader(provider: String, expanded: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onToggle)
            .padding(horizontal = 16.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = provider,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val chevronRotation by animateFloatAsState(if (expanded) 180f else 0f, label = "chevron")
        Icon(
            imageVector = Icons.Filled.KeyboardArrowDown,
            contentDescription = if (expanded) "Collapse" else "Expand",
            modifier = Modifier.size(16.dp).rotate(chevronRotation),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThinkingEffortRow(
    supportedEfforts: List<String>,
    effectiveEffort: String?,
    onEffortSelected: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Thinking",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.weight(1f))
        SingleChoiceSegmentedButtonRow {
            supportedEfforts.forEachIndexed { index, effort ->
                SegmentedButton(
                    selected = effort == effectiveEffort,
                    onClick = { onEffortSelected(effort) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = supportedEfforts.size),
                    // No check glyph, like the web picker.
                    icon = {},
                ) {
                    Text(effort)
                }
            }
        }
    }
}

private fun formatContextSize(size: Long): String =
    if (size >= 1_000) "${formatTokenCount(size)} context" else "$size tokens"

/** UTC: the server's stamp is an absolute instant. */
private val retirementFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("d MMM yyyy").withZone(ZoneOffset.UTC)

private fun formatRetirement(instant: java.time.Instant): String =
    retirementFormatter.format(instant)
