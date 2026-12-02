package fr.louissaglio.kimi.android.ui.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.louissaglio.kimi.android.data.chat.ContextRole
import fr.louissaglio.kimi.android.data.chat.ContextSummary
import fr.louissaglio.kimi.android.data.chat.ContextUsage
import fr.louissaglio.kimi.android.ui.common.formatTokenCount
import kotlin.math.roundToInt

/** The caller hides the ring while the usage is unknown rather than draw it empty. The
 * dialog lists [summary]'s groups once it arrives; [onDetailsOpened] asks for it. */
@Composable
internal fun ContextUsageRing(
    usage: ContextUsage,
    summary: ContextSummary?,
    compactEnabled: Boolean,
    onCompact: () -> Unit,
    onDetailsOpened: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pct = contextUsagePercent(usage.usedTokens, usage.maxTokens)
    val details = "${formatTokenCount(usage.usedTokens)} / ${formatTokenCount(usage.maxTokens)} tokens · $pct%"
    val description =
        "Context usage: ${formatTokenCount(usage.usedTokens)} of ${formatTokenCount(usage.maxTokens)} tokens, $pct%"
    var showDetails by rememberSaveable { mutableStateOf(false) }
    val isHigh = isHighContextUsage(pct)
    val arcColor = if (isHigh) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val trackColor = MaterialTheme.colorScheme.outlineVariant
    Box(
        // The arc sits at the start of the 48dp touch target, against the model chip.
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable {
                showDetails = true
                onDetailsOpened()
            }
            .semantics { contentDescription = description },
        contentAlignment = Alignment.CenterStart,
    ) {
        Canvas(Modifier.padding(start = 2.dp).size(20.dp)) {
            val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
            val inset = stroke.width / 2
            drawCircle(
                color = trackColor,
                radius = (size.minDimension - stroke.width) / 2,
                style = stroke,
            )
            if (pct > 0) {
                drawArc(
                    color = arcColor,
                    startAngle = -90f,
                    sweepAngle = pct * 3.6f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = Size(size.width - stroke.width, size.height - stroke.width),
                    style = stroke,
                )
            }
        }
    }
    if (showDetails) {
        InfoDialog(title = "Context usage", onDismiss = { showDetails = false }) {
            Column {
                Text(
                    text = details,
                    color = if (isHigh) MaterialTheme.colorScheme.error else Color.Unspecified,
                )
                summary?.let { ContextBreakdown(it, Modifier.padding(top = 12.dp)) }
                // No snackbar: the chat's pending divider gives the feedback.
                if (isHigh) {
                    Button(
                        onClick = {
                            showDetails = false
                            onCompact()
                        },
                        enabled = compactEnabled,
                        modifier = Modifier.padding(top = 12.dp),
                    ) {
                        Text("Compact session")
                    }
                }
            }
        }
    }
}

@Composable
private fun ContextBreakdown(summary: ContextSummary, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (group in summary.groups) {
            if (group.tokens <= 0) continue
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = group.role.label,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
                Text(
                    text = "${formatTokenCount(group.tokens)} tokens · ${shareOf(group.tokens, summary.usedTokens)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private val ContextRole.label: String
    get() = when (this) {
        ContextRole.System -> "System prompt"
        ContextRole.Definition -> "Tool definitions"
        ContextRole.User -> "Your messages"
        ContextRole.Reminder -> "Reminders"
        ContextRole.Assistant -> "Assistant"
        ContextRole.Tool -> "Tool results"
        ContextRole.Compaction -> "Compaction summary"
    }

/** A non-empty group never reads 0%. */
private fun shareOf(tokens: Long, used: Long): String {
    if (used <= 0) return "–"
    val pct = (tokens * 100.0 / used).roundToInt()
    return if (pct < 1) "<1%" else "$pct%"
}

internal const val HIGH_CONTEXT_USAGE_PERCENT = 80

internal fun isHighContextUsage(pct: Int): Boolean = pct >= HIGH_CONTEXT_USAGE_PERCENT

/** Rounds up like the web client, so a tiny usage still shows a sliver; clamped because
 * the usage can momentarily exceed the max. */
internal fun contextUsagePercent(used: Long, max: Long): Int {
    if (max <= 0 || used <= 0) return 0
    return ((used * 100 + max - 1) / max).coerceIn(0, 100).toInt()
}
