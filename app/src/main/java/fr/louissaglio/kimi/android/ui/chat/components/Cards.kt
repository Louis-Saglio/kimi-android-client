package fr.louissaglio.kimi.android.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Checkbox
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fr.louissaglio.kimi.android.data.chat.MAIN_AGENT_ID
import fr.louissaglio.kimi.android.data.chat.PendingQuestion

/** The plan body is capped to a share of the height the keyboard leaves, so the
 * answer buttons stay on screen in landscape and with the IME up. */
private val PLAN_MAX_HEIGHT = 240.dp
private val PLAN_MIN_HEIGHT = 72.dp
private const val PLAN_HEIGHT_FRACTION = 0.3f

/** Read where the plan body composes (not in a keyless `remember`), so a rotation or
 * the IME's animation re-derives it without recomposing the rest of the card. */
@Composable
private fun planMaxHeight(): Dp {
    val density = LocalDensity.current
    val windowHeightPx = LocalWindowInfo.current.containerSize.height
    val imePx = WindowInsets.ime.getBottom(density)
    val available = with(density) { ((windowHeightPx - imePx) * PLAN_HEIGHT_FRACTION).toDp() }
    return available.coerceIn(PLAN_MIN_HEIGHT, PLAN_MAX_HEIGHT)
}

@Composable
internal fun ApprovalCard(
    approval: ChatViewModel.PendingApproval,
    queueSize: Int,
    subagentName: String? = null,
    onAllow: () -> Unit,
    onAllowForSession: () -> Unit,
    onDeny: (feedback: String) -> Unit,
) {
    // Keyed by the approval: the next one opens with no message draft, and a plan
    // review's body at the top, not at the previous plan's scroll offset.
    key(approval.approvalId) {
        ApprovalCardBody(approval, queueSize, subagentName, onAllow, onAllowForSession, onDeny)
    }
}

@Composable
private fun ApprovalCardBody(
    approval: ChatViewModel.PendingApproval,
    queueSize: Int,
    subagentName: String?,
    onAllow: () -> Unit,
    onAllowForSession: () -> Unit,
    onDeny: (feedback: String) -> Unit,
) {
    // Null while no message is being written.
    var feedback by rememberSaveable { mutableStateOf<String?>(null) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = buildString {
                    append("Permission request")
                    if (queueSize > 1) append(" — 1 of $queueSize")
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            // [subagentName] is null while the request races ahead of the spawn task frame.
            if (approval.agentId != MAIN_AGENT_ID) {
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
                    Text(
                        text = if (subagentName != null) "Sub-agent · $subagentName" else "Sub-agent",
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            Text(text = approval.toolName, style = MaterialTheme.typography.titleSmall)
            if (approval.summary.isNotBlank()) {
                Text(
                    text = approval.summary,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            approval.plan?.let { plan ->
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .heightIn(max = planMaxHeight())
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        MarkdownBody(plan)
                    }
                }
            }
            val draft = feedback
            if (draft != null) {
                DenyMessageField(
                    text = draft,
                    onTextChange = { feedback = it },
                    onCancel = { feedback = null },
                    onDeny = { onDeny(draft) },
                )
            } else {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    // A plan review keeps Allow and Deny only: a session rule means
                    // nothing for a plan.
                    if (!approval.isPlanReview) {
                        TextButton(onClick = { feedback = "" }) { Text("Deny with message…") }
                    }
                    OutlinedButton(onClick = { onDeny("") }) { Text("Deny") }
                    if (!approval.isPlanReview) {
                        OutlinedButton(onClick = onAllowForSession) { Text("Allow for this session") }
                    }
                    Button(onClick = onAllow) { Text("Allow") }
                }
            }
        }
    }
}

@Composable
private fun DenyMessageField(
    text: String,
    onTextChange: (String) -> Unit,
    onCancel: () -> Unit,
    onDeny: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(focusRequester) { focusRequester.requestFocus() }
    OutlinedTextField(
        value = text,
        onValueChange = onTextChange,
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester),
        label = { Text("Message to Kimi") },
        maxLines = 4,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
    ) {
        TextButton(onClick = onCancel) { Text("Cancel") }
        Button(onClick = onDeny) { Text("Deny") }
    }
}

/** [readOnly] shows a resolved question from its timeline row; [note] is non-null only
 * on a dismissed one. */
@Composable
internal fun QuestionCard(
    question: PendingQuestion,
    queueSize: Int,
    subagentName: String? = null,
    step: Int,
    selections: Map<String, Set<String>>,
    otherTexts: Map<String, String>,
    isStepAnswered: Boolean,
    isSubmittable: Boolean,
    onOptionPicked: (itemId: String, optionId: String) -> Unit,
    onOptionToggled: (itemId: String, optionId: String) -> Unit,
    onOtherTextChange: (itemId: String, text: String) -> Unit,
    onNext: () -> Unit,
    onBack: () -> Unit,
    onSubmit: () -> Unit,
    onDismiss: () -> Unit,
    onMinimize: () -> Unit,
    readOnly: Boolean = false,
    note: String? = null,
    onClose: () -> Unit = {},
) {
    val item = question.items.getOrNull(step) ?: return
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = buildString {
                        append("Question from Kimi")
                        if (readOnly) append(if (note != null) " · dismissed" else " · answered")
                        if (queueSize > 1) append(" — 1 of $queueSize")
                        if (question.items.size > 1) append(" · item ${step + 1} of ${question.items.size}")
                    },
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                if (readOnly) {
                    IconButton(onClick = onClose) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Close",
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                } else {
                    // Purely local, drafts kept: the question's tool row reopens the card.
                    IconButton(onClick = onMinimize) {
                        Icon(
                            imageVector = Icons.Filled.KeyboardArrowDown,
                            contentDescription = "Minimize question",
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
            }
            if (question.agentId != MAIN_AGENT_ID) {
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
                    Text(
                        text = if (subagentName != null) "Sub-agent · $subagentName" else "Sub-agent",
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (item.header.isNotBlank()) {
                    Text(text = item.header, style = MaterialTheme.typography.labelMedium)
                }
                Text(text = item.text, style = MaterialTheme.typography.titleSmall)
                item.options.forEach { option ->
                    val toggle = { onOptionToggled(item.id, option.id) }
                    val pick = { onOptionPicked(item.id, option.id) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable(enabled = !readOnly) { if (item.multiSelect) toggle() else pick() },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (item.multiSelect) {
                            Checkbox(
                                checked = option.id in selections[item.id].orEmpty(),
                                onCheckedChange = { toggle() },
                                // A null handler drops the toggleable semantics in M3;
                                // disabled is still announced.
                                enabled = !readOnly,
                            )
                        } else {
                            RadioButton(
                                selected = option.id in selections[item.id].orEmpty(),
                                onClick = if (readOnly) null else pick,
                            )
                        }
                        Column {
                            Text(text = option.label, style = MaterialTheme.typography.bodyMedium)
                            option.description?.takeIf { it.isNotBlank() }?.let {
                                Text(
                                    text = it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                if (item.allowOther) {
                    OutlinedTextField(
                        value = otherTexts[item.id].orEmpty(),
                        onValueChange = { onOtherTextChange(item.id, it) },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Other answer…") },
                        singleLine = true,
                        enabled = !readOnly,
                    )
                }
                note?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                if (readOnly) {
                    if (step > 0) {
                        OutlinedButton(onClick = onBack) { Text("‹ Back") }
                    }
                    if (step < question.items.lastIndex) {
                        Button(onClick = onNext) { Text("Next ›") }
                    }
                } else {
                    OutlinedButton(onClick = onDismiss) { Text("Dismiss") }
                    if (step > 0) {
                        OutlinedButton(onClick = onBack) { Text("‹ Back") }
                    }
                    if (step < question.items.lastIndex) {
                        Button(onClick = onNext, enabled = isStepAnswered) { Text("Next ›") }
                    } else {
                        Button(onClick = onSubmit, enabled = isSubmittable) { Text("Submit") }
                    }
                }
            }
        }
    }
}
