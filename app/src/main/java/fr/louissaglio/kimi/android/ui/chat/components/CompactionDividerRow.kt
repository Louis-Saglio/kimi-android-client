package fr.louissaglio.kimi.android.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import fr.louissaglio.kimi.android.ui.common.formatTokenCount

@Composable
internal fun CompactionDividerRow(
    item: ChatItem.CompactionDivider,
    onOpenSummary: () -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = item.summary != null) { onOpenSummary() }
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (item.pending) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = dividerLabel(item),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (item.summary != null) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "Open compaction summary",
                modifier = Modifier.size(16.dp).padding(start = 4.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

internal fun dividerLabel(item: ChatItem.CompactionDivider): String {
    if (item.pending) return "Compacting context…"
    val details = compactionDetails(item.compactedCount, item.tokensBefore, item.tokensAfter)
    return if (details.isEmpty()) "Context compacted" else "Context compacted (${details.joinToString(", ")})"
}

/** What the server reported of a compaction, empty when it sent no counter. */
internal fun compactionDetails(compactedCount: Int?, tokensBefore: Long?, tokensAfter: Long?): List<String> = buildList {
    compactedCount?.let { add(if (it == 1) "1 message" else "$it messages") }
    if (tokensBefore != null && tokensAfter != null) {
        add("${formatTokenCount(tokensBefore)} → ${formatTokenCount(tokensAfter)} tokens")
    }
}
