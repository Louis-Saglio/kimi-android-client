package fr.louissaglio.kimi.android.data.chat

import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import fr.louissaglio.kimi.android.di.ApplicationScope
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A null value means the session follows the server default.
 *
 * A write runs on the application scope, so it lands even when the screen that made it
 * is gone by then. Reads and writes take [order] in call order (the mutex is fair): a
 * read returns every value written before it was called. */
@Singleton
class SessionPrefsStore @Inject constructor(
    private val dataStore: DataStore<Preferences>,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val order = Mutex()

    suspend fun model(sessionId: String): String? = read { it[modelKey(sessionId)]?.takeIf(String::isNotBlank) }

    fun setModel(sessionId: String, model: String) = write { it[modelKey(sessionId)] = model.trim() }

    /** Only while [model] is the stored one: a pick made since is kept. */
    fun clearModel(sessionId: String, model: String) = write {
        if (it[modelKey(sessionId)] == model) {
            it.remove(modelKey(sessionId))
            it.remove(unsentModelKey(sessionId))
        }
    }

    fun pickModel(sessionId: String, model: String) = write {
        it[modelKey(sessionId)] = model.trim()
        it[unsentModelKey(sessionId)] = true
    }

    suspend fun effort(sessionId: String): String? = read { it[effortKey(sessionId)]?.takeIf(String::isNotBlank) }

    fun setEffort(sessionId: String, effort: String) = write { it[effortKey(sessionId)] = effort.trim() }

    fun pickEffort(sessionId: String, effort: String) = write {
        it[effortKey(sessionId)] = effort.trim()
        it[unsentEffortKey(sessionId)] = true
    }

    suspend fun unsentPicks(sessionId: String): UnsentPicks = read {
        UnsentPicks(
            model = it[unsentModelKey(sessionId)] == true,
            effort = it[unsentEffortKey(sessionId)] == true,
        )
    }

    fun markPicksSent(sessionId: String) = write {
        it.remove(unsentModelKey(sessionId))
        it.remove(unsentEffortKey(sessionId))
    }

    /** Holds only explicit local picks, never the server-reported mode: a stored value
     * stamps every prompt. */
    suspend fun permission(sessionId: String): String? =
        read { it[permissionKey(sessionId)]?.takeIf(String::isNotBlank) }

    fun setPermission(sessionId: String, permission: String) =
        write { it[permissionKey(sessionId)] = permission.trim() }

    private suspend fun <T> read(get: (Preferences) -> T): T = order.withLock {
        get(
            dataStore.data
                .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
                .first(),
        )
    }

    /** Undispatched, the write queues on [order] before this returns. */
    private fun write(change: (MutablePreferences) -> Unit) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            order.withLock {
                try {
                    dataStore.edit { change(it) }
                } catch (e: IOException) {
                    Log.w(TAG, "Could not store a session pref", e)
                }
            }
        }
    }

    private companion object {
        const val TAG = "SessionPrefsStore"

        fun modelKey(sessionId: String) = stringPreferencesKey("model_for_session_$sessionId")
        fun effortKey(sessionId: String) = stringPreferencesKey("effort_for_session_$sessionId")
        fun permissionKey(sessionId: String) = stringPreferencesKey("permission_for_session_$sessionId")
        fun unsentModelKey(sessionId: String) = booleanPreferencesKey("model_unsent_for_session_$sessionId")
        fun unsentEffortKey(sessionId: String) = booleanPreferencesKey("effort_unsent_for_session_$sessionId")
    }
}

/** A pick made on this device that no accepted prompt has carried yet; the server
 * reports the session's previous value until one does. */
data class UnsentPicks(val model: Boolean, val effort: Boolean)
