package fr.louissaglio.kimi.android.ui.chat

import javax.inject.Inject
import javax.inject.Singleton

/** The summary is too large for nav arguments. Each entry is consumed right after its
 * put, so the map never grows. Main-confined. */
@Singleton
class CompactionSummaryStore @Inject constructor() {

    data class Entry(val summary: String, val tokensBefore: Long?, val tokensAfter: Long?, val compactedCount: Int?)

    private val entries = mutableMapOf<String, Entry>()

    fun put(dividerId: String, entry: Entry) {
        entries[dividerId] = entry
    }

    fun consume(dividerId: String): Entry? = entries.remove(dividerId)
}
