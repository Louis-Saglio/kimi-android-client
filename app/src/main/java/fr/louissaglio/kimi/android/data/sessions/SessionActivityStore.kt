package fr.louissaglio.kimi.android.data.sessions

import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Sessions the user sent a prompt to, so the session list can bump their rows on return:
 * the list does not refresh by itself. Only successful sends are recorded. Nothing is
 * persisted: after process death the disk cache already holds the bumped rows.
 */
@Singleton
class SessionActivityStore @Inject constructor() {

    private val pending = LinkedHashMap<String, Instant>()

    fun record(sessionId: String, at: Instant = Instant.now()) = synchronized(pending) {
        pending[sessionId] = at
    }

    fun consumeAll(): Map<String, Instant> = synchronized(pending) {
        pending.toMap().also { pending.clear() }
    }
}
