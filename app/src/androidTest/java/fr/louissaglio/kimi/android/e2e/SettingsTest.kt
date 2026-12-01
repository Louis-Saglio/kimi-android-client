package fr.louissaglio.kimi.android.e2e

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Settings beyond the connection itself. The server-wide defaults are shared by
 * every scenario of the run, so each scenario puts back what it changed.
 */
@RunWith(AndroidJUnit4::class)
class SettingsTest : E2eTest() {

    @Test
    fun anUnreachableServerIsReportedAsSuch() {
        openSettings()
        typeServer("http://10.0.2.2:1", Bench.info.token)
        hideKeyboard()
        compose.onNodeWithText("Test connection").performClick()

        waitForText("Server unreachable", timeoutMs = 30_000)
    }

    @Test
    fun theDefaultModelAppliesToNewSessions() {
        openSettings()
        try {
            pickDefaultModel("Testkit Thinking")
            backToList()

            openNewSession()
            waitForDescription("Model: Testkit Thinking", substring = true) // ", effort low" follows
        } finally {
            App.openSessionList()
            openSettings()
            pickDefaultModel("testkit-model")
        }
    }

    @Test
    fun theDefaultPermissionModeAppliesToNewSessions() {
        openSettings()
        try {
            pickDefaultPermission("Never Ask")
            backToList()

            openNewSession()
            waitForDescription("Permission mode: Never Ask")
        } finally {
            App.openSessionList()
            openSettings()
            pickDefaultPermission("Always Ask")
        }
    }

    private fun pickDefaultModel(label: String) {
        waitForText("Default model")
        compose.onAllNodes(hasText("Default model") and hasClickAction()).onFirst().performClick()
        waitForText(label)
        compose.onAllNodes(hasText(label) and hasClickAction()).onFirst().performClick()
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasText("Default model") and hasText(label, substring = true))
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun pickDefaultPermission(label: String) {
        waitForText("Default permission")
        compose.onAllNodes(hasText("Default permission") and hasClickAction()).onFirst().performClick()
        waitForText(label)
        compose.onAllNodes(hasText(label) and hasClickAction()).onFirst().performClick()
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasText("Default permission") and hasText(label, substring = true))
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun backToList() {
        compose.onNodeWithContentDescription("Back").performClick()
        waitForDescription("New session")
    }
}
