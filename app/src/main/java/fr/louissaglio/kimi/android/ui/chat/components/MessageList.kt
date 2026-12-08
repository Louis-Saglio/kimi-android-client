package fr.louissaglio.kimi.android.ui.chat

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import fr.louissaglio.kimi.android.data.chat.ChatMessage
import fr.louissaglio.kimi.android.data.chat.ToolPayload

private val AutoScrollThreshold = 32.dp

/** [scrollToItem] tops the row at the viewport start, so a last row taller than the
 * viewport would hide its tail: the overshoot scroll lands the tail at the viewport end. */
internal suspend fun LazyListState.scrollToBottom(itemCount: Int) {
    if (itemCount <= 0) return
    scrollToItem(itemCount - 1)
    val info = layoutInfo
    val last = info.visibleItemsInfo.lastOrNull { it.index == itemCount - 1 }
    if (last != null) {
        val overshoot = (last.offset + last.size - info.viewportEndOffset).toFloat()
        if (overshoot > 0f) scrollBy(overshoot)
    }
}

@Composable
internal fun MessageList(
    items: List<ChatItem>,
    modifier: Modifier = Modifier,
    // Evaluated once, at the first composition, when the history is already in `items`.
    listState: LazyListState = rememberLazyListState(
        initialFirstVisibleItemIndex = items.lastIndex.coerceAtLeast(0),
    ),
    onImageClick: (ChatMessage.Part.Image) -> Unit = {},
    onOpenAttachment: (ChatMessage.Part.Attachment) -> Unit = {},
    loadImageBytes: suspend (ChatMessage.Part.Image) -> ByteArray? = { null },
    onOpenSubagent: (String) -> Unit = {},
    onOpenJob: (String) -> Unit = {},
    onOpenEditDiff: (toolCallId: String, payload: ToolPayload.Edit) -> Unit = { _, _ -> },
    onOpenFileContent: (toolCallId: String, payload: ToolPayload, output: String) -> Unit = { _, _, _ -> },
    onQuestionRowTapped: (toolCallId: String, input: String, output: String) -> Unit = { _, _, _ -> },
    /** By toolCallId; a call with a non-empty list renders as the swarm card. */
    swarmMembers: Map<String, List<SwarmMember>> = emptyMap(),
    onOpenSwarm: (String) -> Unit = {},
    /** Called with the composer prefill: the hint's suggested `Agent(resume=…)` call. */
    onContinueSubagent: (String) -> Unit = {},
    onOpenCompactionSummary: (ChatItem.CompactionDivider) -> Unit = {},
    onContinueTurn: () -> Unit = {},
    onCancelQueuedPrompt: (String) -> Unit = {},
    isContinuing: Boolean = false,
    isLoadingMoreHistory: Boolean = false,
    onHistoryTopReached: () -> Unit = {},
    /** Bumped on send: jumps to the tail even when the reader has scrolled up. */
    scrollToBottomTick: Int = 0,
) {
    // No reverseLayout: its compensation for a growing row scrolls during layout, which
    // crashes ("performMeasureAndLayout called during measure layout"). A top-anchored
    // list re-anchors on the first visible key and never follows the tail by itself, so
    // at-bottom is tracked and re-pinned on every emission.
    val thresholdPx = with(LocalDensity.current) { AutoScrollThreshold.toPx() }
    var isAtBottom by remember { mutableStateOf(true) }
    LaunchedEffect(listState) {
        // A viewport shrink (IME, a taller bottom bar) keeps the scroll offset, so the
        // tail slides out of view and at-bottom flips false.
        var previousViewportEnd: Int? = null
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            val atBottom = last == null ||
                (last.index == info.totalItemsCount - 1 &&
                    last.offset + last.size - info.viewportEndOffset <= thresholdPx)
            atBottom to info.viewportEndOffset
        }.collect { (atBottom, viewportEnd) ->
            // Uses the pre-shrink at-bottom: the fresh value is already false.
            val previousEnd = previousViewportEnd
            if (previousEnd != null && viewportEnd < previousEnd && isAtBottom) {
                listState.scrollBy((previousEnd - viewportEnd).toFloat())
            }
            previousViewportEnd = viewportEnd
            isAtBottom = atBottom
        }
    }
    LaunchedEffect(items) {
        // Runs before the layout pass, so isAtBottom is still the pre-emission value.
        // Keyed on `items`, not its size: a streaming bubble grows without changing it.
        if (isAtBottom && items.isNotEmpty()) {
            listState.scrollToBottom(items.size)
        }
    }
    LaunchedEffect(scrollToBottomTick) {
        if (scrollToBottomTick > 0) listState.scrollToBottom(items.size)
    }
    // The callee ignores a trigger while a page loads or when no older one exists, so
    // a list shorter than the viewport, always near the top, is safe.
    val nearTop by remember { derivedStateOf { listState.firstVisibleItemIndex <= 1 } }
    LaunchedEffect(nearTop) {
        if (nearTop) onHistoryTopReached()
    }
    // The spinner is an overlay, not a row: a top fling can anchor the scroll on a header
    // row, and removing it while a page is prepended resets the scroll to the page's top.
    Box(modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(items, key = ChatItem::id, contentType = { it::class }) { item ->
                when (item) {
                    is ChatItem.UserMessage ->
                        UserBubble(
                            item,
                            onImageClick = onImageClick,
                            onOpenAttachment = onOpenAttachment,
                            loadImageBytes = loadImageBytes,
                            onCancelQueued = onCancelQueuedPrompt,
                        )
                    is ChatItem.AssistantMessage -> AssistantBubble(item)
                    is ChatItem.ToolGroup ->
                        ToolGroupCard(
                            item, onOpenSubagent, onOpenJob, onQuestionRowTapped, onOpenEditDiff, onOpenFileContent,
                            swarmMembers, onOpenSwarm, onContinueSubagent,
                            onImageClick = onImageClick, loadImageBytes = loadImageBytes,
                        )
                    is ChatItem.CompactionDivider ->
                        CompactionDividerRow(item, onOpenSummary = { onOpenCompactionSummary(item) })
                    is ChatItem.CompactionFailed -> CompactionFailedRow(item)
                    is ChatItem.TurnEnd -> TurnEndFooter(item, continueEnabled = !isContinuing, onContinue = onContinueTurn)
                    // The row function produces no bare rows; they stay renderable for previews.
                    is ChatItem.ToolActivity ->
                        ToolRow(
                            item, onOpenSubagent, onOpenJob, onQuestionRowTapped, onOpenEditDiff, onOpenFileContent,
                            swarmMembers, onOpenSwarm, onContinueSubagent,
                            onImageClick = onImageClick, loadImageBytes = loadImageBytes,
                        )
                }
            }
        }
        if (isLoadingMoreHistory) {
            CircularProgressIndicator(
                Modifier.align(Alignment.TopCenter).padding(4.dp).size(20.dp),
                strokeWidth = 2.dp,
            )
        }
    }
}
