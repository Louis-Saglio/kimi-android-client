package fr.louissaglio.kimi.android.data.chat

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first

/** A null value means the session follows the server default. */
@Singleton
class SessionPrefsStore @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    suspend fun model(sessionId: String): String? =
        dataStore.data
            .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
            .first()[stringPreferencesKey("model_for_session_$sessionId")]
            ?.takeIf { it.isNotBlank() }

    suspend fun setModel(sessionId: String, model: String) {
        dataStore.edit { it[stringPreferencesKey("model_for_session_$sessionId")] = model.trim() }
    }

    suspend fun effort(sessionId: String): String? =
        dataStore.data
            .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
            .first()[stringPreferencesKey("effort_for_session_$sessionId")]
            ?.takeIf { it.isNotBlank() }

    suspend fun setEffort(sessionId: String, effort: String) {
        dataStore.edit { it[stringPreferencesKey("effort_for_session_$sessionId")] = effort.trim() }
    }

    /** Holds only explicit local picks, never the server-reported mode: a stored value
     * stamps every prompt. */
    suspend fun permission(sessionId: String): String? =
        dataStore.data
            .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
            .first()[stringPreferencesKey("permission_for_session_$sessionId")]
            ?.takeIf { it.isNotBlank() }

    suspend fun setPermission(sessionId: String, permission: String) {
        dataStore.edit { it[stringPreferencesKey("permission_for_session_$sessionId")] = permission.trim() }
    }
}
