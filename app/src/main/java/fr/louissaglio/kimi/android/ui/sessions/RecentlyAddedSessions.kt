package fr.louissaglio.kimi.android.ui.sessions

import android.os.SystemClock
import fr.louissaglio.kimi.android.data.sessions.Session

/**
 * The sessions the list inserted from a create answer or a socket frame in the last
 * [KEEP_MS]. The server's session index is rebuilt when a workspace appears: the list it
 * serves then leaves out the session that created the workspace, and those created
 * shortly before, until its next reconciliation (every 60 s), while
 * `GET /api/v1/sessions/{id}` still answers. A page that lacks one of these keeps its row.
 */
internal class RecentlyAddedSessions {

    private class Entry(val session: Session, val addedAt: Long)

    private val entries = mutableMapOf<String, Entry>()

    fun add(session: Session) {
        entries[session.id] = Entry(session, SystemClock.elapsedRealtime())
    }

    fun remove(sessionId: String) {
        entries -= sessionId
    }

    fun clear() = entries.clear()

    /** Forgets the sessions [listedIds] holds and those added too long ago; returns the
     * others as they were added. */
    fun missingFrom(listedIds: Set<String>): List<Session> {
        val cutoff = SystemClock.elapsedRealtime() - KEEP_MS
        entries.entries.removeAll { (id, entry) -> id in listedIds || entry.addedAt < cutoff }
        return entries.values.map(Entry::session)
    }

    private companion object {
        /** The reconciliation period, with a margin for the reconciliation itself. */
        const val KEEP_MS = 90_000L
    }
}
