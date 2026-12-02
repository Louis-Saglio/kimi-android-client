package fr.louissaglio.kimi.android.data.sessions

/** What the list socket tells the session list: a row to add, replace or remove, a
 * cache to invalidate, or a gap to heal. */
sealed interface SessionListEvent {

    /**
     * A dropped (or initially failed) connection was re-established. The server never
     * replays the events of the gap, so the collector re-syncs the list from REST once.
     */
    data object Reconnected : SessionListEvent

    /** A session created (a fork included) or restored by any client, this one too. */
    data class SessionAdded(val session: Session) : SessionListEvent

    /** The whole current state of [session], sent on every title, prompt, activity or
     * pending-interaction change, for sessions the list may never have loaded. */
    data class SessionUpdated(
        val session: Session,
        /** "completed" | "interrupted" | "failed"; null before the first ended turn. */
        val lastTurnOutcome: String?,
    ) : SessionListEvent

    /** Archived or deleted by any client, this one too. */
    data class SessionRemoved(val sessionId: String) : SessionListEvent

    /** The server's config or its model catalog changed: the app's cached config and
     * model list are stale. */
    data object ConfigInvalidated : SessionListEvent
}
