package fr.louissaglio.kimi.android.data.search

import fr.louissaglio.kimi.android.data.settings.ServerSettings
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SearchRepository @Inject constructor(
    private val searchApi: SearchApi,
) {

    suspend fun search(
        settings: ServerSettings,
        query: String,
        pageToken: String? = null,
        sessionId: String? = null,
    ): Result<SearchPage> =
        searchApi.search(settings, query, pageToken, sessionId)
}
