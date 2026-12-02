package fr.louissaglio.kimi.android.e2e

import android.view.KeyEvent
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import fr.louissaglio.kimi.android.e2e.Model.say
import fr.louissaglio.kimi.android.e2e.Model.withUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The model a session uses, its thinking effort, its context window, compaction. */
@RunWith(AndroidJUnit4::class)
class ModelTest : E2eTest() {

    @Test
    fun theChosenModelAndEffortReachTheModel() {
        Bench.script(marker, say("Answered by the thinking model"))
        openNewSession()

        openModelSheet()
        compose.onAllNodes(hasText("Testkit Thinking") and hasClickAction()).onFirst().performClick()
        waitForDescription("Model: Testkit Thinking", substring = true)
        openModelSheet()
        // The effort options show once the sheet knows the new model's efforts.
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasText("high") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodes(hasText("high") and hasClickAction()).onFirst().performClick()
        compose.waitForIdle()
        pressBack()
        waitForDescription("effort high", substring = true)

        send("$marker think hard")

        waitForText("Answered by the thinking model")
        val request = Bench.requests(marker).first()
        assertEquals("testkit-think-model", request.model)
        assertTrue("effort not sent: ${request.options}", request.options.toString().contains("high"))
    }

    @Test
    fun theContextRingShowsTheTurnsUsage() {
        Bench.script(marker, withUsage(input = 52_000, output = 1_000, step = say("A big context")))
        openNewSession()

        send("$marker fill the context")

        waitForText("A big context")
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasContentDescription("Context usage: 53k of 262.1k tokens", substring = true))
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun compactingTheSessionOpensItsSummary() {
        Bench.script(marker, say("Some history to compact"), say("Summary of $marker so far"))
        openNewSession()
        send("$marker build some history")
        waitForText("Some history to compact")

        compose.onNodeWithContentDescription("Session options").performClick()
        compose.onNodeWithText("Compact session").performClick()

        waitForDescription("Open compaction summary")
        compose.onNodeWithContentDescription("Open compaction summary").performClick()
        waitForText("Summary of $marker so far")
    }

    private fun openModelSheet() {
        waitForDescription("Model:", substring = true)
        compose.onAllNodes(hasContentDescription("Model:", substring = true)).onFirst().performClick()
    }

    private fun pressBack() {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
    }
}
