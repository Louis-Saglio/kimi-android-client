package fr.louissaglio.kimi.android.ui.chat

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.compose.extendedspans.ExtendedSpans
import com.mikepenz.markdown.compose.extendedspans.RoundedCornerSpanPainter
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.markdownAnnotator
import com.mikepenz.markdown.model.markdownAnnotatorConfig
import com.mikepenz.markdown.model.markdownExtendedSpans
import com.mikepenz.markdown.model.markdownPadding
import com.mikepenz.markdown.model.rememberStreamingMarkdownState
import kotlinx.coroutines.runBlocking

/**
 * The streaming state is append-only and parses only the growing tail, while the
 * timeline publishes full text snapshots: [StreamingMarkdownFeed] turns each snapshot
 * into an append, and a reset (another message in this slot) re-keys the state.
 */
@Composable
internal fun MarkdownBody(text: String, modifier: Modifier = Modifier) {
    // Alpha-black darkens whatever bubble the code sits in; a fixed color would not.
    val codeSurface = Color.Black.copy(alpha = 0.3f)
    var generation by remember { mutableIntStateOf(0) }
    val feed = remember(generation) { StreamingMarkdownFeed() }
    if (feed.classify(text) == StreamingMarkdownFeed.Action.Reset) {
        generation++ // converges next frame: the fresh feed classifies the same text as Append
    }
    val state = key(generation) { rememberStreamingMarkdownState() }
    if (feed.fed.isEmpty() && text.isNotEmpty()) {
        // Seeded synchronously: a zero-height first frame would detach MessageList's
        // bottom pin.
        runBlocking { state.append(text) }
        feed.markFed(text)
    }
    val latestText by rememberUpdatedState(text)
    LaunchedEffect(state) {
        // Conflating is safe: a skipped snapshot is a prefix of the latest one.
        snapshotFlow { latestText }.collect { target ->
            when (val action = feed.classify(target)) {
                is StreamingMarkdownFeed.Action.Append -> {
                    state.append(action.chunk)
                    feed.markFed(target)
                }
                else -> Unit // Reset is handled by the generation bump in composition
            }
        }
    }
    Markdown(
        streamingMarkdownState = state,
        modifier = modifier,
        colors = markdownColor(
            text = LocalContentColor.current,
            codeBackground = codeSurface,
            inlineCodeBackground = codeSurface,
        ),
        typography = markdownTypography(
            h1 = MaterialTheme.typography.headlineSmall,
            h2 = MaterialTheme.typography.titleLarge,
            h3 = MaterialTheme.typography.titleMedium,
            h4 = MaterialTheme.typography.titleSmall,
            h5 = MaterialTheme.typography.titleSmall,
            h6 = MaterialTheme.typography.titleSmall,
            text = MaterialTheme.typography.bodyMedium,
            paragraph = MaterialTheme.typography.bodyMedium,
            ordered = MaterialTheme.typography.bodyMedium,
            bullet = MaterialTheme.typography.bodyMedium,
            list = MaterialTheme.typography.bodyMedium,
            textLink = TextLinkStyles(
                style = SpanStyle(
                    color = MaterialTheme.colorScheme.primary,
                    textDecoration = TextDecoration.Underline,
                ),
            ),
        ),
        padding = markdownPadding(indentList = 16.dp),
        // A single \n is a line break in chat; the GFM default mangles assistant messages.
        annotator = markdownAnnotator(config = markdownAnnotatorConfig(eolAsNewLine = true)),
        // ExtendedSpans holds per-node draw state: a shared instance scrambles chip
        // positions across paragraphs.
        extendedSpans = markdownExtendedSpans(
            extendedSpans = { ExtendedSpans(RoundedCornerSpanPainter()) },
        ),
    )
}
