package fr.louissaglio.kimi.android.ui.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.louissaglio.kimi.android.data.chat.AGENT_SWARM_TOOL_NAME
import fr.louissaglio.kimi.android.data.chat.AgentCallDisplay
import fr.louissaglio.kimi.android.data.chat.BashOutputs
import fr.louissaglio.kimi.android.data.chat.ChatMessage
import fr.louissaglio.kimi.android.data.chat.EditDiffs
import fr.louissaglio.kimi.android.data.chat.FetchUrlOutputs
import fr.louissaglio.kimi.android.data.chat.GlobOutputs
import fr.louissaglio.kimi.android.data.chat.GrepResultParser
import fr.louissaglio.kimi.android.data.chat.ToolDetailFields
import fr.louissaglio.kimi.android.data.chat.ToolMedia
import fr.louissaglio.kimi.android.data.chat.ToolPayload
import fr.louissaglio.kimi.android.data.chat.ToolPreview
import fr.louissaglio.kimi.android.data.chat.agentResumeCallOf
import fr.louissaglio.kimi.android.ui.common.formatFileSize
import fr.louissaglio.kimi.android.ui.common.icons.ClockIcon
import fr.louissaglio.kimi.android.ui.common.icons.DocumentIcon
import fr.louissaglio.kimi.android.ui.common.icons.EditIcon
import fr.louissaglio.kimi.android.ui.common.icons.GlobeIcon
import fr.louissaglio.kimi.android.ui.common.icons.ImageIcon
import fr.louissaglio.kimi.android.ui.common.icons.LinkIcon
import fr.louissaglio.kimi.android.ui.common.icons.SearchIcon
import fr.louissaglio.kimi.android.ui.common.icons.SparklesIcon
import fr.louissaglio.kimi.android.ui.common.icons.WorkspaceIcon
import fr.louissaglio.kimi.android.ui.theme.diffColors
import fr.louissaglio.kimi.android.ui.theme.successColor
import fr.louissaglio.kimi.android.ui.theme.warningColor

@Composable
private fun ToolStatusIcon(status: ToolStatus, runningDescription: String, modifier: Modifier = Modifier) {
    when (status) {
        ToolStatus.Running -> CircularProgressIndicator(
            modifier = modifier.semantics { contentDescription = runningDescription },
            strokeWidth = 1.5.dp,
        )
        ToolStatus.Done -> Text(
            text = "✓",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.successColor,
        )
        ToolStatus.Error -> Text(
            text = "✗",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
internal fun ToolGroupCard(
    group: ChatItem.ToolGroup,
    onOpenSubagent: (String) -> Unit = {},
    onOpenJob: (String) -> Unit = {},
    onQuestionRowTapped: (toolCallId: String, input: String, output: String) -> Unit = { _, _, _ -> },
    onOpenEditDiff: (toolCallId: String, payload: ToolPayload.Edit) -> Unit = { _, _ -> },
    onOpenFileContent: (toolCallId: String, payload: ToolPayload, output: String) -> Unit = { _, _, _ -> },
    swarmMembers: Map<String, List<SwarmMember>> = emptyMap(),
    onOpenSwarm: (String) -> Unit = {},
    onContinueSubagent: (String) -> Unit = {},
    onImageClick: (ChatMessage.Part.Image) -> Unit = {},
    loadImageBytes: suspend (ChatMessage.Part.Image) -> ByteArray? = { null },
) {
    val status = when {
        group.tools.any { it.status == ToolStatus.Running } -> ToolStatus.Running
        group.tools.any { it.status == ToolStatus.Error } -> ToolStatus.Error
        else -> ToolStatus.Done
    }
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ToolStatusIcon(status, runningDescription = "Tools running", modifier = Modifier.size(12.dp))
                Text(
                    text = buildString {
                        append(group.tools.size)
                        append(if (group.tools.size == 1) " tool call · " else " tool calls · ")
                        append(
                            when (status) {
                                ToolStatus.Running -> "running"
                                ToolStatus.Done -> "done"
                                ToolStatus.Error -> "error"
                            },
                        )
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            group.tools.forEachIndexed { index, tool ->
                if (index > 0) HorizontalDivider()
                ToolRow(
                    tool, onOpenSubagent, onOpenJob, onQuestionRowTapped, onOpenEditDiff, onOpenFileContent, swarmMembers,
                    onOpenSwarm, onContinueSubagent, onImageClick = onImageClick, loadImageBytes = loadImageBytes,
                )
            }
        }
    }
}

@Composable
private fun SwarmCard(
    activity: ChatItem.ToolActivity,
    members: List<SwarmMember>,
    onOpenSwarm: (String) -> Unit,
) {
    val detailColor = MaterialTheme.colorScheme.onSurfaceVariant
    val payload = activity.payload as? ToolPayload.AgentSwarm
    val progress = SwarmProgress.of(
        members,
        expectedTotal = payload?.expectedTotal,
        toolRunning = activity.status == ToolStatus.Running,
    )
    val (chipStatus, chipLabel) = when (progress.status) {
        SwarmAggregateStatus.Running -> SubagentStatus.Working to "Running"
        SwarmAggregateStatus.Failed -> SubagentStatus.Failed to "Failed"
        SwarmAggregateStatus.Cancelled -> SubagentStatus.Cancelled to "Cancelled"
        SwarmAggregateStatus.Completed -> SubagentStatus.Completed to "Completed"
    }
    val danger = progress.status == SwarmAggregateStatus.Failed || activity.status == ToolStatus.Error
    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpenSwarm(activity.id) },
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = if (danger) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.error)
        } else {
            CardDefaults.outlinedCardBorder()
        },
    ) {
        Column(Modifier.padding(vertical = 4.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = SparklesIcon,
                    contentDescription = null,
                    modifier = Modifier
                        .size(14.dp),
                    tint = detailColor,
                )
                Text(
                    text = "Swarm",
                    style = MaterialTheme.typography.labelMedium,
                )
                Text(
                    text = activity.preview,
                    style = MaterialTheme.typography.labelMedium,
                    color = detailColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (members.size == 1) "1 member" else "${members.size} members",
                    style = MaterialTheme.typography.labelMedium,
                    color = detailColor,
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "Open swarm",
                    modifier = Modifier.size(16.dp),
                    tint = detailColor,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SubagentStatusChip(chipStatus, label = chipLabel)
                Text(
                    text = "${progress.done}/${progress.total}",
                    style = MaterialTheme.typography.labelMedium,
                    color = detailColor,
                )
            }
            SwarmPhaseBar(progress)
            Text(
                text = progress.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = detailColor,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp),
            )
            progress.modelLine?.let { modelLine ->
                Text(
                    text = modelLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = detailColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun SwarmPhaseBar(progress: SwarmProgress) {
    val segments = buildList {
        if (progress.queued > 0) {
            add(SwarmBarSegment(MaterialTheme.colorScheme.outlineVariant, progress.queued))
        }
        if (progress.working > 0) {
            add(SwarmBarSegment(MaterialTheme.colorScheme.primary, progress.working))
        }
        if (progress.suspended > 0) {
            add(SwarmBarSegment(MaterialTheme.warningColor, progress.suspended))
        }
        if (progress.completed > 0) {
            add(SwarmBarSegment(MaterialTheme.successColor, progress.completed))
        }
        if (progress.failed > 0) {
            add(SwarmBarSegment(MaterialTheme.colorScheme.error, progress.failed))
        }
        if (progress.cancelled > 0) {
            add(SwarmBarSegment(MaterialTheme.colorScheme.outlineVariant, progress.cancelled))
        }
    }
    val remainder = progress.total - progress.members
    if (segments.isEmpty() && remainder <= 0) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .height(4.dp)
            .clip(MaterialTheme.shapes.small)
            .semantics { contentDescription = progress.countsLine },
    ) {
        segments.forEach { segment ->
            Box(
                Modifier
                    .weight(segment.count.toFloat())
                    .fillMaxHeight()
                    .background(segment.color),
            )
        }
        if (remainder > 0) {
            Box(
                Modifier
                    .weight(remainder.toFloat())
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            )
        }
    }
}

private data class SwarmBarSegment(val color: Color, val count: Int)

/** A row that opens another screen (sub-agent page, job, diff, file) never expands: that
 * screen shows more than the details would. A background Bash row's result is only the
 * `task_id:` stub; its output lives on the job screen. An `AskUserQuestion` row never
 * expands either: the question card replaces its raw JSON. */
@Composable
internal fun ToolRow(
    activity: ChatItem.ToolActivity,
    onOpenSubagent: (String) -> Unit = {},
    onOpenJob: (String) -> Unit = {},
    onQuestionRowTapped: (toolCallId: String, input: String, output: String) -> Unit = { _, _, _ -> },
    onOpenEditDiff: (toolCallId: String, payload: ToolPayload.Edit) -> Unit = { _, _ -> },
    onOpenFileContent: (toolCallId: String, payload: ToolPayload, output: String) -> Unit = { _, _, _ -> },
    swarmMembers: Map<String, List<SwarmMember>> = emptyMap(),
    onOpenSwarm: (String) -> Unit = {},
    onContinueSubagent: (String) -> Unit = {},
    onImageClick: (ChatMessage.Part.Image) -> Unit = {},
    loadImageBytes: suspend (ChatMessage.Part.Image) -> ByteArray? = { null },
) {
    val swarmMemberList = swarmMembers[activity.id].orEmpty()
    if (activity.name == AGENT_SWARM_TOOL_NAME && swarmMemberList.isNotEmpty()) {
        SwarmCard(activity, swarmMemberList, onOpenSwarm)
        return
    }
    activity.agentCall?.let { agentCall ->
        Column(Modifier.fillMaxWidth()) {
            AgentSpawnRow(activity, agentCall, onOpenSubagent, onOpenJob)
            if (activity.resumeHint != null || activity.nextStep != null) {
                AgentNextStepSection(
                    nextStep = activity.nextStep,
                    resumeHint = activity.resumeHint,
                    prefill = activity.agentResumePrefill(),
                    onContinue = onContinueSubagent,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
        }
        return
    }
    val detailColor = MaterialTheme.colorScheme.onSurfaceVariant
    val linkedSubagentId = activity.subagentId
    val linkedBashTaskId = activity.bashTaskId
    val isQuestionRow = activity.name == "AskUserQuestion"
    val editPayload = activity.payload as? ToolPayload.Edit
    val readPayload = activity.payload as? ToolPayload.Read
    val writePayload = activity.payload as? ToolPayload.Write
    val filePayload: ToolPayload? = readPayload ?: writePayload
    val bashPayload = activity.payload as? ToolPayload.Bash
    val globPayload = activity.payload as? ToolPayload.Glob
    val webSearchPayload = activity.payload as? ToolPayload.WebSearch
    val fetchUrlPayload = activity.payload as? ToolPayload.FetchUrl
    val grepPayload = activity.payload as? ToolPayload.Grep
    val lookupPayload = globPayload ?: webSearchPayload ?: fetchUrlPayload ?: grepPayload
    val cronCreatePayload = activity.payload as? ToolPayload.CronCreate
    val cronDeletePayload = activity.payload as? ToolPayload.CronDelete
    // CronList carries no args, so it has no payload.
    val isCronListRow = activity.name == "CronList"
    // A wait-any WaitFor has no task_id.
    val linkedTaskControlId = when (val payload = activity.payload) {
        is ToolPayload.TaskOutput -> payload.taskId
        is ToolPayload.TaskStop -> payload.taskId
        is ToolPayload.WaitFor -> payload.taskId
        else -> null
    }
    val linkedJobTaskId = linkedBashTaskId ?: linkedTaskControlId
    val readMediaPayload = activity.payload as? ToolPayload.ReadMedia
    val exitPlanPayload = activity.payload as? ToolPayload.ExitPlanMode
    val updateGoalPayload = activity.payload as? ToolPayload.UpdateGoal
    val editDiff = remember(editPayload) { editPayload?.let { EditDiffs.of(it.oldString, it.newString) } }
    val detailFields = remember(activity.args) { ToolDetailFields.of(activity.args) }
    val bashOutput = remember(bashPayload, activity.output) {
        if (bashPayload != null) BashOutputs.of(activity.output) else null
    }
    // Glob and Grep parse successes only: an error output is tool prose. A null parse
    // renders the output verbatim.
    val globOutput = remember(globPayload, activity.output, activity.status) {
        if (globPayload != null && activity.status != ToolStatus.Error) GlobOutputs.of(activity.output) else null
    }
    val fetchUrlOutput = remember(fetchUrlPayload, activity.output) {
        if (fetchUrlPayload != null) FetchUrlOutputs.of(activity.output) else null
    }
    val grepResult = remember(grepPayload, activity.output, activity.status) {
        if (grepPayload != null && activity.status != ToolStatus.Error) {
            GrepResultParser.of(activity.output, grepPayload.outputMode)
        } else {
            null
        }
    }
    // A parsed lookup row shows no args table, so it expands only when its own
    // details have something to show.
    val lookupExpandable = when {
        fetchUrlPayload != null -> true
        globPayload != null -> activity.output.isNotBlank() || globPayload.path != null || globPayload.includeIgnored
        webSearchPayload != null -> activity.output.isNotBlank()
        grepPayload != null -> activity.output.isNotBlank() || grepPayload.hasNonDefaultKnobs
        else -> false
    }
    val expandable = !isQuestionRow && editPayload == null && filePayload == null && linkedSubagentId == null &&
        linkedJobTaskId == null &&
        (lookupExpandable || cronCreatePayload != null || activity.media.isNotEmpty() || (lookupPayload == null &&
            (detailFields.isNotEmpty() || activity.input.isNotBlank() || activity.output.isNotBlank())))
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(
                    enabled = expandable || linkedSubagentId != null || linkedJobTaskId != null ||
                        isQuestionRow || editPayload != null || filePayload != null,
                ) {
                    if (isQuestionRow) onQuestionRowTapped(activity.id, activity.input, activity.output)
                    else if (editPayload != null) onOpenEditDiff(activity.id, editPayload)
                    else if (filePayload != null) onOpenFileContent(activity.id, filePayload, activity.output)
                    else if (expandable) expanded = !expanded
                    else if (linkedSubagentId != null) onOpenSubagent(linkedSubagentId)
                    else linkedJobTaskId?.let(onOpenJob)
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // A text glyph: material-icons-core has no terminal icon.
            if (activity.name == "Bash") {
                Text(
                    text = ">_",
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = detailColor,
                )
            } else {
                Icon(
                    imageVector = when {
                        editPayload != null -> EditIcon
                        filePayload != null -> DocumentIcon
                        globPayload != null -> SearchIcon
                        webSearchPayload != null -> GlobeIcon
                        fetchUrlPayload != null -> LinkIcon
                        grepPayload != null -> SearchIcon
                        cronCreatePayload != null || cronDeletePayload != null || isCronListRow -> ClockIcon
                        readMediaPayload != null -> ImageIcon
                        else -> Icons.Filled.Build
                    },
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = detailColor,
                )
            }
            val rowPreview = when {
                fetchUrlPayload != null -> hostFirstUrl(fetchUrlPayload.url)
                grepPayload != null -> "/${ToolPreview.oneLine(grepPayload.pattern)}/"
                isCronListRow -> "list schedules"
                exitPlanPayload != null -> "Plan ready for review"
                updateGoalPayload != null -> ""
                else -> activity.preview
            }
            Text(
                text = activity.name.ifBlank { "tool" },
                style = MaterialTheme.typography.labelMedium,
                color = detailColor,
            )
            if (rowPreview.isNotBlank()) {
                Text(
                    text = rowPreview,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = if (webSearchPayload != null || isCronListRow || exitPlanPayload != null) {
                        null
                    } else {
                        FontFamily.Monospace
                    },
                    color = detailColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            if (editPayload != null && editPayload.replaceAll) {
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
                    Text(
                        text = "All",
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            if (writePayload != null && writePayload.append) {
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
                    Text(
                        text = "append",
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            if (cronCreatePayload != null && !cronCreatePayload.recurring) {
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
                    Text(
                        text = "one-shot",
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            readMediaPayload?.cropLabel?.let { label ->
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
                    Text(
                        text = label,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            updateGoalPayload?.let { payload ->
                // The diff palettes are reused for their contrast-checked
                // container/content pairs.
                val (container, content) = when (payload.badgeColor) {
                    ToolPayload.UpdateGoal.BadgeColor.SUCCESS ->
                        MaterialTheme.diffColors.addedContainer to MaterialTheme.diffColors.addedContent
                    ToolPayload.UpdateGoal.BadgeColor.ERROR ->
                        MaterialTheme.diffColors.removedContainer to MaterialTheme.diffColors.removedContent
                    ToolPayload.UpdateGoal.BadgeColor.PRIMARY ->
                        MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
                    ToolPayload.UpdateGoal.BadgeColor.NEUTRAL ->
                        MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
                }
                Surface(color = container, shape = MaterialTheme.shapes.small) {
                    Text(
                        text = payload.status,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = content,
                    )
                }
            }
            if (editDiff != null) {
                Text(
                    text = "+${editDiff.addedCount}",
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.successColor,
                )
                Text(
                    text = "−${editDiff.removedCount}",
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            readPayload?.rangeLabel?.let { label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = detailColor,
                )
            }
            if (writePayload != null) {
                Text(
                    text = "${writePayload.lineCount} lines · ${formatFileSize(writePayload.byteSize)}",
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = detailColor,
                )
            }
            (grepPayload?.path ?: grepPayload?.glob)?.let { scope ->
                Text(
                    text = scope,
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = detailColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (activity.media.isNotEmpty()) ToolMediaIndicator(activity.media, tint = detailColor)
            ToolStatusIcon(activity.status, runningDescription = "Tool running", modifier = Modifier.size(12.dp))
            if (expandable) {
                val chevronRotation by animateFloatAsState(if (expanded) 180f else 0f, label = "chevron")
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (expanded) "Collapse tool details" else "Expand tool details",
                    modifier = Modifier
                        .size(16.dp)
                        .rotate(chevronRotation),
                    tint = detailColor,
                )
            }
            if (linkedSubagentId != null) {
                // A bare clickable Icon, here and below: an IconButton's touch-target
                // padding would misalign the glyph with the expand chevron.
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "Open sub-agent",
                    modifier = Modifier
                        .size(16.dp)
                        .clickable { onOpenSubagent(linkedSubagentId) },
                    tint = detailColor,
                )
            }
            if (editPayload != null) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "Open diff",
                    modifier = Modifier
                        .size(16.dp)
                        .clickable { onOpenEditDiff(activity.id, editPayload) },
                    tint = detailColor,
                )
            }
            if (filePayload != null) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "Open file",
                    modifier = Modifier
                        .size(16.dp)
                        .clickable { onOpenFileContent(activity.id, filePayload, activity.output) },
                    tint = detailColor,
                )
            }
            if (linkedJobTaskId != null) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "Open job",
                    modifier = Modifier
                        .size(16.dp)
                        .clickable { onOpenJob(linkedJobTaskId) },
                    tint = detailColor,
                )
            }
        }
        // Expanded, the details already show the whole live output.
        if (activity.liveTail.isNotEmpty() && !(expanded && expandable)) {
            LiveOutputTail(activity.liveTail, color = detailColor)
        }
        if (expanded && expandable) {
            Column(
                modifier = Modifier.padding(bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                when {
                    bashPayload != null -> {
                        bashPayload.description?.let { description ->
                            Text(
                                text = description,
                                style = MaterialTheme.typography.bodySmall,
                                color = detailColor,
                            )
                        }
                        BashCommandBlock(bashPayload.command)
                        BashChipsRow(bashPayload, activity)
                    }
                    globPayload != null -> GlobChipsRow(globPayload)
                    grepPayload != null -> GrepChipsRow(grepPayload)
                    cronCreatePayload != null -> {
                        // The prompt in full: the args table one-lines its values.
                        ToolDetailBlock(text = cronCreatePayload.prompt, color = MaterialTheme.colorScheme.surfaceVariant)
                    }
                    fetchUrlPayload != null -> {
                        SelectionContainer {
                            Text(
                                text = fetchUrlPayload.url,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                    // The query already leads the row.
                    webSearchPayload != null -> Unit
                    exitPlanPayload != null -> {
                        if (exitPlanPayload.optionLabels.isNotEmpty()) {
                            ExitPlanOptionsRow(exitPlanPayload.optionLabels)
                        }
                        if (detailFields.isNotEmpty()) {
                            ToolArgsTable(detailFields)
                        } else if (activity.input.isNotBlank()) {
                            ToolDetailBlock(text = activity.input, color = MaterialTheme.colorScheme.surfaceVariant)
                        }
                    }
                    detailFields.isNotEmpty() -> {
                        ToolArgsTable(detailFields)
                    }
                    activity.input.isNotBlank() ->
                        ToolDetailBlock(text = activity.input, color = MaterialTheme.colorScheme.surfaceVariant)
                }
                if (activity.output.isNotBlank()) {
                    val outputColor = if (activity.status == ToolStatus.Error) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    }
                    when {
                        globOutput != null -> {
                            GlobResultHeader(globOutput)
                            ToolDetailBlock(text = globOutput.lines.joinToString("\n"), color = outputColor)
                        }
                        webSearchPayload != null -> WebSearchResultBlock(activity.output, color = outputColor)
                        grepPayload != null -> when (val result = grepResult) {
                            // One line failing the mode's grammar makes the whole output
                            // verbatim, never a half-parsed mix.
                            null -> ToolDetailBlock(text = activity.output, color = outputColor)
                            is GrepResultParser.Result.Content -> {
                                GrepContentResults(result, outputColor)
                                GrepNotices(result.notices)
                            }
                            is GrepResultParser.Result.FileList -> {
                                GrepFilesHeader(result.paths.size)
                                ToolDetailBlock(text = result.paths.joinToString("\n"), color = outputColor)
                                GrepNotices(result.notices)
                            }
                            is GrepResultParser.Result.Counts -> {
                                GrepCountResults(result, outputColor)
                                GrepNotices(result.notices)
                            }
                        }
                        fetchUrlOutput != null -> {
                            fetchUrlOutput.note?.let { note ->
                                Text(
                                    text = note,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = detailColor,
                                )
                            }
                            ToolDetailBlock(text = fetchUrlOutput.content, color = outputColor)
                        }
                        else -> {
                            ToolDetailBlock(
                                text = bashOutput?.output ?: activity.output,
                                color = outputColor,
                                pinnedToBottom = activity.status == ToolStatus.Running,
                            )
                            bashOutput?.exitCode?.let { code ->
                                // is_error already turned the status glyph red.
                                Surface(color = MaterialTheme.colorScheme.error, shape = MaterialTheme.shapes.small) {
                                    Text(
                                        text = "exit $code",
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onError,
                                    )
                                }
                            }
                        }
                    }
                }
                if (activity.media.isNotEmpty()) {
                    ToolMediaBlock(activity.media, loadImageBytes = loadImageBytes, onImageClick = onImageClick)
                }
            }
        }
    }
}

@Composable
private fun ToolMediaIndicator(media: List<ToolMedia>, tint: Color) {
    val images = media.count { it.kind == ToolMedia.Kind.Image }
    val videos = media.size - images
    val description = listOfNotNull(
        images.takeIf { it > 0 }?.let { if (it == 1) "1 image" else "$it images" },
        videos.takeIf { it > 0 }?.let { if (it == 1) "1 video" else "$it videos" },
    ).joinToString(", ")
    Row(
        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(imageVector = ImageIcon, contentDescription = null, modifier = Modifier.size(12.dp), tint = tint)
        if (media.size > 1) {
            Text(text = "${media.size}", style = MaterialTheme.typography.labelSmall, color = tint)
        }
    }
}

/** A video is only a filename chip: playback is out of scope. */
@Composable
private fun ToolMediaBlock(
    media: List<ToolMedia>,
    loadImageBytes: suspend (ChatMessage.Part.Image) -> ByteArray?,
    onImageClick: (ChatMessage.Part.Image) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        media.forEach { item ->
            val image = item.toImagePart()
            if (image != null) {
                Column {
                    HistoryImageThumbnail(
                        image = image,
                        loadImageBytes = loadImageBytes,
                        onClick = { onImageClick(image) },
                        contentDescription = item.name?.let { "Tool result image $it" } ?: "Tool result image",
                    )
                    if (item.name != null) {
                        Text(
                            text = item.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.width(120.dp),
                        )
                    }
                }
            } else {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.clearAndSetSemantics {
                        contentDescription = item.name?.let { "Video $it" } ?: "Video"
                    },
                ) {
                    Text(
                        text = "▶ ${item.name ?: "video"}",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** [agentSpawnTap] is null while the spawn's link is unknown; the row is then inert. */
internal sealed interface AgentSpawnTap {
    data class Subagent(val subagentId: String) : AgentSpawnTap
    data class Job(val taskId: String) : AgentSpawnTap
}

/** The child's page, foreground or background; a background spawn whose child is not
 * known yet opens its task's job page. */
internal fun ChatItem.ToolActivity.agentSpawnTap(): AgentSpawnTap? {
    val call = agentCall ?: return null
    subagentId?.let { return AgentSpawnTap.Subagent(it) }
    return if (call.background) agentTaskId?.let(AgentSpawnTap::Job) else null
}

/** The `resume_hint:` block's `Agent(resume=…)` call text, verbatim; null when there is
 * none, and Continue then never shows. */
internal fun ChatItem.ToolActivity.agentResumePrefill(): String? =
    resumeHint?.let(::agentResumeCallOf)

@Composable
private fun AgentSpawnRow(
    activity: ChatItem.ToolActivity,
    agentCall: AgentCallDisplay,
    onOpenSubagent: (String) -> Unit,
    onOpenJob: (String) -> Unit,
) {
    val detailColor = MaterialTheme.colorScheme.onSurfaceVariant
    val tap = activity.agentSpawnTap()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(enabled = tap != null) {
                when (val target = tap) {
                    is AgentSpawnTap.Subagent -> onOpenSubagent(target.subagentId)
                    is AgentSpawnTap.Job -> onOpenJob(target.taskId)
                    null -> Unit
                }
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.Build,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = detailColor,
        )
        Text(
            text = "${agentCall.agentName} sub-agent",
            style = MaterialTheme.typography.labelMedium,
            color = detailColor,
        )
        if (agentCall.prompt.isNotBlank()) {
            Text(
                text = agentCall.prompt,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = detailColor,
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        if (agentCall.background) {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
                Text(
                    text = "Background",
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        ToolStatusIcon(activity.status, runningDescription = "Tool running", modifier = Modifier.size(12.dp))
        if (tap is AgentSpawnTap.Subagent) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "Open sub-agent",
                modifier = Modifier
                    .size(16.dp)
                    .clickable { onOpenSubagent(tap.subagentId) },
                tint = detailColor,
            )
        }
        if (tap is AgentSpawnTap.Job) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "Open job",
                modifier = Modifier
                    .size(16.dp)
                    .clickable { onOpenJob(tap.taskId) },
                tint = detailColor,
            )
        }
    }
}

/** Continue only prefills the composer: no resume endpoint exists, so the server runs
 * the sent `Agent(resume=…)` call as the next prompt's tool call. */
@Composable
internal fun AgentNextStepSection(
    nextStep: String?,
    resumeHint: String?,
    prefill: String?,
    onContinue: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small, modifier = modifier) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "Next step",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            nextStep?.let { copy ->
                Text(copy, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            resumeHint?.let { copy ->
                Text(copy, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (prefill != null) {
                TextButton(onClick = { onContinue(prefill) }, modifier = Modifier.align(Alignment.End)) {
                    Text("Continue")
                }
            }
        }
    }
}

/** One text per line, so a long line ellipsizes instead of wrapping the others out. */
@Composable
private fun LiveOutputTail(lines: List<String>, color: Color) {
    Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        lines.forEach { line ->
            Text(
                text = line,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ToolDetailBlock(text: String, color: Color, pinnedToBottom: Boolean = false) {
    val scrollState = rememberScrollState()
    if (pinnedToBottom) {
        LaunchedEffect(text) { scrollState.scrollTo(scrollState.maxValue) }
    }
    Surface(color = color, shape = MaterialTheme.shapes.small) {
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 240.dp)
                .verticalScroll(scrollState)
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

@Composable
private fun BashCommandBlock(command: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.small) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 240.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Text(
                text = "\$ ",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = command,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

/** The timeout comes from [activity], not [payload], so it matches the job screen. */
@Composable
private fun BashChipsRow(payload: ToolPayload.Bash, activity: ChatItem.ToolActivity) {
    val timeoutSeconds = activity.timeoutSeconds
    val timeoutDisabled = activity.timeoutDisabled
    if (payload.cwd == null && timeoutSeconds == null && !timeoutDisabled) return
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        payload.cwd?.let { cwd ->
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.weight(1f, fill = false),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = WorkspaceIcon,
                        contentDescription = null,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = cwd,
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (timeoutSeconds != null || timeoutDisabled) {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
                Text(
                    // An explicit timeout wins over disable_timeout, as in BashTimeout.
                    text = if (timeoutSeconds != null) "⏱ ${timeoutSeconds}s" else "no timeout",
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

@Composable
private fun ExitPlanOptionsRow(labels: List<String>) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.forEach { label ->
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
                Text(
                    text = label,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

/** No height cap: [ToolDetailFields] one-lines every value. */
@Composable
private fun ToolArgsTable(fields: List<ToolDetailFields.Field>) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            fields.forEach { field ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = field.label,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = field.value,
                        modifier = Modifier.weight(2f),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        }
    }
}

@Composable
private fun GlobChipsRow(payload: ToolPayload.Glob) {
    if (payload.path == null && !payload.includeIgnored) return
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        payload.path?.let { path ->
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.weight(1f, fill = false),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = WorkspaceIcon,
                        contentDescription = null,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = path,
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (payload.includeIgnored) {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
                Text(
                    text = "including ignored",
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

@Composable
private fun GlobResultHeader(output: GlobOutputs.Lifted) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = if (output.lines.size == 1) "1 match" else "${output.lines.size} matches",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (output.truncatedCount != null) {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
                Text(
                    text = "truncated",
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

@Composable
private fun GrepChipsRow(payload: ToolPayload.Grep) {
    if (!payload.hasNonDefaultKnobs) return
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (payload.caseInsensitive) GrepChip("ignore case")
        payload.contextChips.forEach { GrepChip(it) }
        if (payload.multiline) GrepChip("multiline")
        if (payload.includeIgnored) GrepChip("include hidden")
        payload.type?.let { GrepChip("type: $it") }
    }
}

@Composable
private fun GrepChip(label: String) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

/** No truncation chip: Grep reports truncation in its notices. */
@Composable
private fun GrepFilesHeader(pathCount: Int) {
    Text(
        text = if (pathCount == 1) "1 match" else "$pathCount matches",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun GrepContentResults(result: GrepResultParser.Result.Content, color: Color) {
    Surface(color = color, shape = MaterialTheme.shapes.small) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 240.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            result.items.forEachIndexed { index, item ->
                when (item) {
                    is GrepResultParser.ContentItem.Separator -> Spacer(Modifier.height(4.dp))
                    is GrepResultParser.ContentItem.Group -> {
                        // A separator already supplied the gap above this group.
                        if (index > 0 && result.items[index - 1] !is GrepResultParser.ContentItem.Separator) {
                            Spacer(Modifier.height(4.dp))
                        }
                        Text(
                            text = item.path,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        item.lines.forEach { line -> GrepContentLine(line) }
                    }
                }
            }
        }
    }
}

@Composable
private fun GrepContentLine(line: GrepResultParser.ContentLine) {
    if (line.context) {
        Text(
            text = line.text,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "${line.number}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = line.text,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

@Composable
private fun GrepCountResults(result: GrepResultParser.Result.Counts, color: Color) {
    result.summary?.let { summary ->
        Text(
            text = summary,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Surface(color = color, shape = MaterialTheme.shapes.small) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 240.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            result.entries.forEach { entry ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = entry.path,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small) {
                        Text(
                            text = "${entry.count}",
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GrepNotices(notices: List<String>) {
    notices.forEach { notice ->
        Text(
            text = notice,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun WebSearchResultBlock(output: String, color: Color) {
    Surface(color = color, shape = MaterialTheme.shapes.small) {
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 240.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            MarkdownBody(output)
        }
    }
}

/** `example.com/docs/…`: the host, then the path's first segment. */
internal fun hostFirstUrl(url: String): String {
    val trimmed = url.trim()
    val uri = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return ToolPreview.oneLine(trimmed)
    val host = uri.host ?: return ToolPreview.oneLine(trimmed)
    val authority = if (uri.port >= 0) "$host:${uri.port}" else host
    val path = uri.rawPath?.trim('/')?.takeIf { it.isNotEmpty() } ?: return authority
    val first = path.substringBefore('/')
    return if (first.length == path.length) "$authority/$first" else "$authority/$first/…"
}
