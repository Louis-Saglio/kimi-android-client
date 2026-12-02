package fr.louissaglio.kimi.android.e2e

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.louissaglio.kimi.android.e2e.Model.say
import org.junit.Assert.assertEquals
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
    fun aDefaultModelChangedElsewhereAppliesToSessionsCreatedInTheApp() {
        Bench.script(marker, say("On the new default"))
        // The app keeps the server's config in memory once read.
        openSettings()
        waitForDefaultModel("testkit-model")
        backToList()
        awaitLiveList()
        try {
            Bench.setDefaultModel("testkit-think")

            compose.onNodeWithContentDescription("New session").performClick()
            compose.onAllNodes(hasSetTextAction() and hasAnyAncestor(isDialog())).onFirst()
                .performTextReplacement(Bench.info.workspace)
            compose.onNodeWithText("Create").performClick()
            waitForDescription("Model: Testkit Thinking", substring = true)
            send("$marker which model")
            waitForText("On the new default")
            assertEquals("testkit-think-model", Bench.requests(marker).first().model)

            compose.onNodeWithContentDescription("Back").performClick()
            openSettings()
            waitForDefaultModel("Testkit Thinking")
        } finally {
            // Through the app, which then holds the restored value whatever it cached.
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
        waitForDefaultModel(label)
    }

    private fun waitForDefaultModel(label: String) {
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
