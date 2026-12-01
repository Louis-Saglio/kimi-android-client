package fr.louissaglio.kimi.android.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import fr.louissaglio.kimi.android.ui.common.icons.BoltIcon
import fr.louissaglio.kimi.android.ui.common.icons.HandIcon
import fr.louissaglio.kimi.android.ui.common.icons.ShieldIcon

/** The declaration order is the sheet's row order; do not sort by wire value. yolo is
 * the middle mode because the dangerous-command guard still asks in yolo, while auto
 * gates nothing. */
enum class PermissionMode(
    val wire: String,
    val label: String,
    val description: String,
    val icon: ImageVector,
) {
    AlwaysAsk(
        "manual",
        "Always Ask",
        "Auto-read only; everything else needs your approval first",
        HandIcon,
    ),
    AskWhenNeeded(
        "yolo",
        "Ask When Needed",
        "Routine edits and commands run automatically; risky actions, questions, and plans still ask",
        ShieldIcon,
    ),
    NeverAsk(
        "auto",
        "Never Ask",
        "Never interrupts you; everything runs and is decided automatically",
        BoltIcon,
    ),
    ;

    companion object {
        fun fromWire(wire: String?): PermissionMode? = entries.firstOrNull { it.wire == wire }
    }
}

internal val PermissionMode.tint: Color
    @Composable get() = when (this) {
        PermissionMode.AlwaysAsk -> MaterialTheme.colorScheme.onSurfaceVariant
        PermissionMode.AskWhenNeeded -> MaterialTheme.colorScheme.tertiary
        PermissionMode.NeverAsk -> MaterialTheme.colorScheme.error
    }

/** No confirmation even for Never Ask, like the web client: its error tint carries the
 * risk. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PermissionPickerSheet(
    current: PermissionMode?,
    onSelected: (PermissionMode) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(bottom = 24.dp)) {
            PermissionMode.entries.forEach { mode ->
                val tint = mode.tint
                SheetCheckRow(
                    title = mode.label,
                    subtitle = mode.description,
                    titleColor = if (mode == PermissionMode.NeverAsk) tint else Color.Unspecified,
                    checked = mode == current,
                    onClick = { onSelected(mode) },
                    leading = {
                        Icon(
                            imageVector = mode.icon,
                            contentDescription = null,
                            tint = tint,
                        )
                    },
                )
            }
        }
    }
}
