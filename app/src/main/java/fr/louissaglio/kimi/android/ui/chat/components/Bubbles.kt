package fr.louissaglio.kimi.android.ui.chat

import android.content.ClipData
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.louissaglio.kimi.android.data.chat.ChatMessage
import fr.louissaglio.kimi.android.ui.common.formatTimestamp
import fr.louissaglio.kimi.android.ui.theme.successColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@Composable
private fun CopyableMessage(
    text: String,
    copied: Boolean,
    onCopiedChange: (Boolean) -> Unit,
    onCancel: (() -> Unit)? = null,
    content: @Composable (longPress: Modifier) -> Unit,
) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var menuExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_500)
            onCopiedChange(false)
        }
    }
    Box {
        content(
            Modifier
                .longPressable { menuExpanded = true }
                .semantics {
                    onLongClick(label = "Message options") {
                        menuExpanded = true
                        true
                    }
                },
        )
        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
            DropdownMenuItem(
                text = { Text("Copy") },
                onClick = {
                    scope.launch {
                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(text, text)))
                        onCopiedChange(true)
                        menuExpanded = false
                    }
                },
            )
            if (onCancel != null) {
                DropdownMenuItem(
                    text = { Text("Cancel") },
                    onClick = {
                        menuExpanded = false
                        onCancel()
                    },
                )
            }
        }
    }
}

@Composable
internal fun UserBubble(
    message: ChatItem.UserMessage,
    onImageClick: (ChatMessage.Part.Image) -> Unit = {},
    onOpenAttachment: (ChatMessage.Part.Attachment) -> Unit = {},
    loadImageBytes: suspend (ChatMessage.Part.Image) -> ByteArray? = { null },
    /** Called with the prompt id; only a queued prompt offers it. */
    onCancelQueued: (String) -> Unit = {},
) {
    var copied by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Column(horizontalAlignment = Alignment.End) {
            CopyableMessage(
                message.text,
                copied,
                onCopiedChange = { copied = it },
                onCancel = if (message.queued != null) ({ onCancelQueued(message.id) }) else null,
            ) { longPress ->
                val bubbleShape = MaterialTheme.shapes.large.copy(bottomEnd = CornerSize(4.dp))
                Surface(
                    modifier = Modifier
                        .widthIn(max = 320.dp)
                        .clip(bubbleShape)
                        .then(longPress),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = bubbleShape,
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (message.text.isNotBlank()) MarkdownBody(text = message.text)
                        message.images.forEach { image ->
                            Column {
                                HistoryImageThumbnail(
                                    image = image,
                                    loadImageBytes = loadImageBytes,
                                    onClick = { onImageClick(image) },
                                )
                                if (image.name != null) {
                                    Text(
                                        text = image.name,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.width(120.dp),
                                    )
                                }
                            }
                        }
                        message.attachments.forEach { attachment ->
                            AttachmentChipRow(attachment = attachment, onClick = { onOpenAttachment(attachment) })
                        }
                    }
                }
            }
            val caption = when {
                copied -> "✓ Copied"
                message.steerWaiting -> "Waiting for the current step to finish"
                // Where a queued prompt stands matters more than when it was sent.
                message.queued != null -> "Queued #${message.queued}"
                message.createdAt != null -> formatTimestamp(message.createdAt)
                else -> null
            }
            if (caption != null) {
                Text(
                    text = caption,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (copied) MaterialTheme.successColor else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp, end = 4.dp),
                )
            }
        }
    }
}

/** No bubble on purpose, as on the web. Live and final messages share this path. */
@Composable
internal fun AssistantBubble(message: ChatItem.AssistantMessage) {
    var copied by remember { mutableStateOf(false) }
    CopyableMessage(message.text, copied, onCopiedChange = { copied = it }) { longPress ->
        Column(
            Modifier
                .fillMaxWidth()
                .then(longPress),
        ) {
            if (message.thinking.isNotBlank()) {
                Text(
                    text = message.thinking,
                    style = MaterialTheme.typography.bodySmall,
                    fontStyle = FontStyle.Italic,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (message.text.isNotBlank()) Spacer(Modifier.size(6.dp))
            }
            if (message.text.isNotBlank()) MarkdownBody(text = message.text)
            if (copied) {
                Text(
                    text = "✓ Copied",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.successColor,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

/** The only visual mark of a turn that stopped early, and of why it stopped. A
 * [ChatItem.TurnEnd.continuable] turn also offers to resume it. */
@Composable
internal fun TurnEndFooter(item: ChatItem.TurnEnd, continueEnabled: Boolean, onContinue: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = item.label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
        if (item.continuable) {
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = onContinue, enabled = continueEnabled) {
                Text("Continue")
            }
        }
    }
}

/** material-icons-core has no copy icon: two overlapping outlined sheets, the
 * front one filled with the chat background so the strokes do not cross. */
@Composable
internal fun CopyGlyph(tint: Color, background: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = Stroke(width = 1.2.dp.toPx())
        val radius = CornerRadius(2.dp.toPx())
        val sheet = Size(size.width * 0.62f, size.height * 0.62f)
        drawRoundRect(
            color = tint,
            topLeft = Offset(size.width - sheet.width, 0f),
            size = sheet,
            cornerRadius = radius,
            style = stroke,
        )
        drawRoundRect(
            color = background,
            topLeft = Offset(0f, size.height - sheet.height),
            size = sheet,
            cornerRadius = radius,
        )
        drawRoundRect(
            color = tint,
            topLeft = Offset(0f, size.height - sheet.height),
            size = sheet,
            cornerRadius = radius,
            style = stroke,
        )
    }
}

/** Unlike `combinedClickable`, never consumes the down event: the link taps and
 * clickables inside watch the stream without consuming, so a consuming parent would
 * cancel them. Only a fired long-press's release is consumed, so the child does not fire. */
private fun Modifier.longPressable(onLongPress: () -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(pass = PointerEventPass.Initial, requireUnconsumed = false)
        val slop = viewConfiguration.touchSlop
        while (true) {
            val event = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                awaitPointerEvent(PointerEventPass.Initial)
            }
            if (event == null) {
                onLongPress()
                awaitPointerEvent(PointerEventPass.Initial).changes
                    .forEach { if (it.changedToUpIgnoreConsumed()) it.consume() }
                break
            }
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) break
            if ((change.position - down.position).getDistance() > slop) break
        }
    }
}
