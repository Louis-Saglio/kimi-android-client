package fr.louissaglio.kimi.android.e2e

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/** Settings → Test connection, against the real server. */
@RunWith(AndroidJUnit4::class)
class ConnectionTest : E2eTest() {

    @Test
    fun theServerTokenConnects() {
        openSettings()
        typeServer(Bench.info.serverUrl, Bench.info.token)
        testConnection()
        waitForText("Connection successful")
    }

    @Test
    fun aWrongTokenIsReportedAsSuch() {
        openSettings()
        typeServer(Bench.info.serverUrl, "not-the-token")
        testConnection()
        waitForText("Authentication failed: wrong token")
    }

    private fun testConnection() {
        hideKeyboard()
        compose.onNodeWithText("Test connection").performClick()
    }
}
