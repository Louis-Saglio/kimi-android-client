package fr.louissaglio.kimi.android.data

import java.time.format.DateTimeParseException

/**
 * Catches only the parsers' own failures ([IllegalArgumentException] is the parent of
 * kotlinx.serialization's), so a bug or a cancellation stays a crash instead of a
 * silently dropped frame, as it would with `runCatching`.
 */
internal inline fun <T> parseOrNull(onFailure: (RuntimeException) -> Unit = {}, block: () -> T): T? =
    try {
        block()
    } catch (e: IllegalArgumentException) {
        onFailure(e)
        null
    } catch (e: DateTimeParseException) {
        onFailure(e)
        null
    }
