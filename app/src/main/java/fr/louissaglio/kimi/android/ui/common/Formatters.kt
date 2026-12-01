package fr.louissaglio.kimi.android.ui.common

import android.text.format.DateUtils
import java.time.Duration
import java.time.Instant

/** The framework owns the strings and their localization; the no-Context overload
 * keeps this callable from any composable. */
internal fun formatTimestamp(instant: Instant): String =
    DateUtils.getRelativeTimeSpanString(
        instant.toEpochMilli(), System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS,
    ).toString()

/** One truncated decimal, dropped when zero: "25.5k", "1M". */
private fun scaled(count: Long, divisor: Long, suffix: String): String {
    val whole = count / divisor
    val tenth = count % divisor * 10 / divisor
    return if (tenth == 0L) "$whole$suffix" else "$whole.$tenth$suffix"
}

internal fun formatTokenCount(count: Long): String = when {
    count >= 1_000_000 -> scaled(count, 1_000_000, "M")
    count >= 1_000 -> scaled(count, 1_000, "k")
    else -> "$count"
}

/** Decimal units, like the web client's chip labels. */
internal fun formatFileSize(bytes: Long): String = when {
    bytes >= 1_000_000 -> scaled(bytes, 1_000_000, " MB")
    bytes >= 1_000 -> scaled(bytes, 1_000, " kB")
    else -> "$bytes B"
}

internal fun formatElapsed(duration: Duration): String {
    val totalSeconds = duration.seconds.coerceAtLeast(0)
    val hours = totalSeconds / 3_600
    val minutes = totalSeconds % 3_600 / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}
