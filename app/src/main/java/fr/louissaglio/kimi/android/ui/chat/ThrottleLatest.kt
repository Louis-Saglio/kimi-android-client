package fr.louissaglio.kimi.android.ui.chat

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow

/** The first value at once, then the latest at most once per [periodMillis]. */
internal fun <T> Flow<T>.throttleLatest(periodMillis: Long): Flow<T> = flow {
    conflate().collect { value ->
        emit(value)
        delay(periodMillis)
    }
}

/** Every published row list costs a Markdown parse per visible bubble. */
internal const val ROWS_INTERVAL_MILLIS = 100L
