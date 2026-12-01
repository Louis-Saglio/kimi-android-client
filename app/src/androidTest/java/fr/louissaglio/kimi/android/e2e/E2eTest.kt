package fr.louissaglio.kimi.android.e2e

import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import fr.louissaglio.kimi.android.MainActivity
import java.util.UUID
import org.junit.Rule

/**
 * Base of the end-to-end scenarios: the real app against the bench's real Kimi
 * Code server. Helpers act like a user (taps, typing) and wait on what the
 * screen shows; nothing reaches into the app's internals.
 */
abstract class E2eTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    /** Unique per test: put it in every prompt so the bench routes this test's script to it. */
    protected val marker = "e2e-" + UUID.randomUUID().toString().take(8)

    /** Points the app at the bench server through the Settings screen (once per test run). */
    protected fun connectToBench() {
        if (connected) return
        openSettings()
        typeServer(Bench.info.serverUrl, Bench.info.token)
        hideKeyboard()
        compose.onNodeWithText("Save").performClick()
        waitForText("Settings saved")
        compose.onNodeWithContentDescription("Back").performClick()
        connected = true
    }

    protected fun openSettings() {
        compose.onNodeWithContentDescription("Settings").performClick()
    }

    protected fun typeServer(url: String, token: String) {
        compose.onNodeWithTag("serverUrlField").performTextReplacement(url)
        compose.onNodeWithTag("tokenField").performTextReplacement(token)
    }

    /** Creates a session in the bench workspace from the session list and waits for its chat. */
    protected fun startSession() {
        connectToBench()
        compose.onNodeWithContentDescription("New session").performClick()
        compose.onAllNodes(hasSetTextAction() and hasAnyAncestor(isDialog())).onFirst()
            .performTextReplacement(Bench.info.workspace)
        compose.onNodeWithText("Create").performClick()
        waitForDescription("Message input")
    }

    protected fun send(text: String) {
        compose.onNodeWithContentDescription("Message input").performTextReplacement(text)
        compose.onNodeWithContentDescription("Send").performClick()
    }

    protected fun waitForText(text: String, substring: Boolean = true, timeoutMs: Long = TIMEOUT_MS) {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
        }
    }

    protected fun waitForDescription(description: String, timeoutMs: Long = TIMEOUT_MS) {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()
        }
    }

    protected fun isShown(text: String): Boolean =
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    protected fun firstNodeWithText(text: String): SemanticsNodeInteraction =
        compose.onAllNodesWithText(text, substring = true).onFirst()

    /** The keyboard can cover buttons after typing; a click would land on it. */
    protected fun hideKeyboard() {
        compose.runOnIdle {
            val imm = compose.activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(compose.activity.window.decorView.windowToken, 0)
        }
    }

    protected fun eventually(timeoutMs: Long = TIMEOUT_MS, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "condition not met within $timeoutMs ms" }
            Thread.sleep(100)
        }
    }

    companion object {
        const val TIMEOUT_MS = 15_000L

        // Settings persist on disk for the whole run, which shares one bench server.
        private var connected = false
    }
}
