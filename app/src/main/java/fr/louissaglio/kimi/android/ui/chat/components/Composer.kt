package fr.louissaglio.kimi.android.ui.chat

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.louissaglio.kimi.android.data.chat.ContextSummary
import fr.louissaglio.kimi.android.data.chat.ContextUsage
import fr.louissaglio.kimi.android.ui.common.formatFileSize
import fr.louissaglio.kimi.android.ui.common.icons.SparklesIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ChatInputBar(
    text: String,
    isSending: Boolean,
    isWorking: Boolean,
    /** A send steers the running turn; false sends a prompt even while working. */
    steers: Boolean,
    attachments: List<PendingAttachment>,
    modelLabel: String?,
    /** Null on effort-less models. */
    modelEffort: String?,
    /** Null until the `agent` frame lands. */
    permissionMode: PermissionMode?,
    swarmMode: Boolean,
    contextUsage: ContextUsage?,
    contextSummary: ContextSummary?,
    compactEnabled: Boolean,
    onCompact: () -> Unit,
    onContextDetailsOpened: () -> Unit,
    onModelClick: () -> Unit,
    onPermissionClick: () -> Unit,
    onSwarmModeToggle: () -> Unit,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onAttach: () -> Unit,
    onAttachmentRemoved: (String) -> Unit,
) {
    val canSend = (text.isNotBlank() || attachments.isNotEmpty()) && !isSending
    // Relies on the manifest's adjustResize.
    Surface(modifier = Modifier.imePadding()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (attachments.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(attachments, key = PendingAttachment::localId) { attachment ->
                        AttachmentChip(attachment = attachment, onRemove = { onAttachmentRemoved(attachment.localId) })
                    }
                }
            }
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Column {
                    TextField(
                        value = text,
                        onValueChange = onTextChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = "Message input" },
                        placeholder = { Text(if (steers) "Steer the running turn…" else "Message Kimi…") },
                        maxLines = 5,
                        // No ImeAction.Send: it would replace the return key and block
                        // multi-line prompts.
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            disabledContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = onAttach,
                            enabled = !isSending,
                            modifier = Modifier.semantics { contentDescription = "Attach a file" },
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null)
                        }
                        // The model chip ellipsizes in this weighted zone, so the row never
                        // overflows and clips the send button.
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            modelLabel?.let { label ->
                                ModelChip(
                                    model = label,
                                    effort = modelEffort,
                                    onClick = onModelClick,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                            }
                            contextUsage?.let {
                                ContextUsageRing(
                                    usage = it,
                                    summary = contextSummary,
                                    compactEnabled = compactEnabled,
                                    onCompact = onCompact,
                                    onDetailsOpened = onContextDetailsOpened,
                                )
                            }
                            permissionMode?.let { PermissionModeChip(mode = it, onClick = onPermissionClick) }
                            SwarmModeChip(selected = swarmMode, onToggle = onSwarmModeToggle)
                        }
                        val sendButton = @Composable {
                            FilledIconButton(
                                onClick = onSend,
                                enabled = canSend,
                                modifier = Modifier.semantics { contentDescription = "Send" },
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                            }
                        }
                        if (isWorking) {
                            // error/onError, not errorContainer/error, which inverts in dark
                            // theme. material-icons-core has no stop glyph.
                            FilledIconButton(
                                onClick = onStop,
                                modifier = Modifier.semantics { contentDescription = "Stop" },
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError,
                                ),
                            ) {
                                Box(
                                    Modifier
                                        .size(14.dp)
                                        .clip(MaterialTheme.shapes.extraSmall)
                                        .background(MaterialTheme.colorScheme.onError),
                                )
                            }
                            if (steers) {
                                Button(
                                    onClick = onSend,
                                    enabled = canSend,
                                    modifier = Modifier.heightIn(min = 48.dp),
                                    // M3's 24dp sides leave the middle zone too narrow on a
                                    // 360dp phone.
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                ) {
                                    Text("Steer")
                                }
                            } else {
                                sendButton()
                            }
                        } else {
                            sendButton()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelChip(model: String, effort: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    AssistChip(
        onClick = onClick,
        label = {
            Text(
                text = if (effort != null) "$model · $effort" else model,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        modifier = modifier
            .padding(start = 4.dp)
            .semantics {
                contentDescription = if (effort != null) "Model: $model, effort $effort" else "Model: $model"
            },
        trailingIcon = {
            Icon(
                imageVector = Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                modifier = Modifier.size(AssistChipDefaults.IconSize),
            )
        },
        colors = AssistChipDefaults.assistChipColors(
            labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
            trailingIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        border = null,
    )
}

/** Icon-only: the mode changes rarely, the glyph and tint carry the risk signal, and a
 * label would overflow the composer row. */
@Composable
private fun PermissionModeChip(mode: PermissionMode, onClick: () -> Unit) {
    val tint = mode.tint
    AssistChip(
        onClick = onClick,
        // The label slot gives the chevron the chip's standard icon spacing.
        label = {
            Icon(
                imageVector = Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                modifier = Modifier.size(AssistChipDefaults.IconSize),
                tint = tint,
            )
        },
        modifier = Modifier.semantics { contentDescription = "Permission mode: ${mode.label}" },
        leadingIcon = {
            Icon(
                imageVector = mode.icon,
                contentDescription = null,
                modifier = Modifier.size(AssistChipDefaults.IconSize),
            )
        },
        colors = AssistChipDefaults.assistChipColors(leadingIconContentColor = tint),
        border = null,
    )
}

/** Icon-only: a "Swarm" label would starve the weighted model chip. */
@Composable
private fun SwarmModeChip(selected: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    IconToggleButton(
        checked = selected,
        onCheckedChange = { onToggle() },
        modifier = modifier
            .semantics { contentDescription = "Swarm mode" },
        colors = IconButtonDefaults.iconToggleButtonColors(
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    ) {
        Icon(
            imageVector = SparklesIcon,
            contentDescription = null,
            modifier = Modifier.size(AssistChipDefaults.IconSize),
        )
    }
}

@Composable
private fun AttachmentChip(
    attachment: PendingAttachment,
    onRemove: () -> Unit,
) {
    val failed = attachment.status == PendingAttachment.Status.Failed
    Surface(
        shape = MaterialTheme.shapes.small,
        color = if (failed) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(
            modifier = Modifier.padding(start = 6.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AttachmentThumbnail(attachment)
            Column {
                Text(
                    text = attachment.name,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 140.dp),
                )
                Text(
                    text = formatFileSize(attachment.sizeBytes),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (attachment.status == PendingAttachment.Status.Uploading) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .size(14.dp)
                        .semantics { contentDescription = "Uploading ${attachment.name}" },
                    strokeWidth = 1.5.dp,
                )
            }
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(MaterialTheme.shapes.small)
                    .clickable(onClick = onRemove)
                    .semantics { contentDescription = "Remove ${attachment.name}" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun AttachmentThumbnail(attachment: PendingAttachment) {
    val thumbnail by produceState<ImageBitmap?>(initialValue = null, attachment.bytes) {
        if (attachment.isImage) {
            value = withContext(Dispatchers.Default) { decodeSampledThumbnail(attachment.bytes.value, THUMBNAIL_PX) }
        }
    }
    val bitmap = thumbnail
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            modifier = Modifier
                .size(36.dp)
                .clip(MaterialTheme.shapes.small),
            contentScale = ContentScale.Crop,
        )
    } else {
        CopyGlyph(
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            background = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier
                .size(36.dp)
                .padding(8.dp),
        )
    }
}

internal const val THUMBNAIL_PX = 128

internal fun decodeSampledThumbnail(bytes: ByteArray, targetPx: Int): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= targetPx && bounds.outHeight / (sample * 2) >= targetPx) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
}
