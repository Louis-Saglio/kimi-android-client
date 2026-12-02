package fr.louissaglio.kimi.android.e2e

import android.content.Context
import android.util.Log
import android.view.KeyEvent
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.printToLog
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.Before
import org.junit.Rule
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/**
 * Base of the end-to-end scenarios: the real app against the bench's real Kimi
 * Code server. Scenarios act like a user (taps, typing) and wait on what the
 * screen shows. Server state a scenario only needs as a starting point (a
 * session, its history) is set up through the bench, then the app is moved
 * there with its own links.
 */
abstract class E2eTest {

    @get:Rule(order = 0)
    val compose = createEmptyComposeRule()

    /** On failure, logs what the screen showed: logcat tag `E2E`, in the run's report. */
    @get:Rule(order = 1)
    val dumpScreenOnFailure = object : TestWatcher() {
        override fun failed(e: Throwable, description: Description) {
            runCatching { compose.onAllNodes(isRoot()).onFirst().printToLog("E2E", maxDepth = 60) }
        }
    }

    /** Unique per test: put it in every prompt so the bench routes this test's script to it. */
    protected val marker = "e2e-" + UUID.randomUUID().toString().take(8)

    @Before
    fun startOnTheSessionList() {
        App.openSessionList()
        connectToBench()
    }

    /** Points the app at the bench server through the Settings screen (once per run: it persists). */
    private fun connectToBench() {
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

    /**
     * Creates a session on the server (running [prompts] to the end of their turns —
     * script them first) and opens its chat. Returns the session id.
     */
    protected fun openNewSession(title: String? = null, vararg prompts: String, permissionMode: String? = null): String {
        val id = Bench.createSession(title = title, prompts = prompts.toList(), permissionMode = permissionMode)
        App.openSession(id)
        waitForDescription("Message input")
        return id
    }

    /** Types [text] and sends it once Send is enabled (the session may still be loading);
     * returns when the composer has taken it (the field cleared). */
    protected fun send(text: String) {
        compose.onNodeWithContentDescription("Message input").performTextReplacement(text)
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasContentDescription("Send") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        // The keyboard opening with the typing moves the composer: a tap injected
        // mid-move can miss, so tap again as a user would until the field clears.
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (true) {
            compose.onNodeWithContentDescription("Send").performClick()
            val taken = runCatching {
                compose.waitUntil(3_000) {
                    compose.onAllNodes(hasContentDescription("Message input") and hasText(text)).fetchSemanticsNodes().isEmpty()
                }
            }.isSuccess
            if (taken) return
            check(System.currentTimeMillis() < deadline) { "the composer never took \"$text\"" }
            Log.w("E2E", "Send tap missed for \"$text\"; tapping again")
        }
    }

    protected fun waitForText(text: String, substring: Boolean = true, timeoutMs: Long = TIMEOUT_MS) {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
        }
    }

    protected fun waitForDescription(description: String, substring: Boolean = false, timeoutMs: Long = TIMEOUT_MS) {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithContentDescription(description, substring = substring).fetchSemanticsNodes().isNotEmpty()
        }
    }

    protected fun waitUntilGone(text: String, timeoutMs: Long = TIMEOUT_MS) {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isEmpty()
        }
    }

    /**
     * Waits until a node matching [matcher] is shown, scrolling the screen's list to
     * it as a user would. Session list rows inserted above the first visible one
     * land out of view (see docs/e2e-coverage.md, gaps), so a list row is never
     * expected on screen without scrolling.
     */
    protected fun waitForInList(matcher: SemanticsMatcher, timeoutMs: Long = TIMEOUT_MS) {
        compose.waitUntil(timeoutMs) {
            runCatching { compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(matcher) }
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /** Creates sessions elsewhere until one shows in the session list without a refresh:
     * the list's socket, which opens after the screen shows, is then connected. */
    protected fun awaitLiveList() {
        var attempt = 0
        eventually {
            val title = "Live list ${attempt++} $marker"
            Bench.createSession(title = title)
            runCatching { waitForInList(hasText(title), timeoutMs = 2_000) }.isSuccess
        }
    }

    protected fun waitUntilNoDescription(description: String, timeoutMs: Long = TIMEOUT_MS) {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isEmpty()
        }
    }

    protected fun isShown(text: String, exact: Boolean = false): Boolean =
        compose.onAllNodesWithText(text, substring = !exact).fetchSemanticsNodes().isNotEmpty()

    protected fun isDescriptionShown(description: String): Boolean =
        compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()

    protected fun pressBack() {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
    }

    protected fun firstNodeWithText(text: String): SemanticsNodeInteraction =
        compose.onAllNodesWithText(text, substring = true).onFirst()

    /** The keyboard can cover buttons after typing; a click would land on it. */
    protected fun hideKeyboard() {
        val activity = App.activity
        compose.runOnIdle {
            val imm = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(activity.window.decorView.windowToken, 0)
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
