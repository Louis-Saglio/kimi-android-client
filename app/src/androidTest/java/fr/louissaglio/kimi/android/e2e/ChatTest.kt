package fr.louissaglio.kimi.android.e2e

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import fr.louissaglio.kimi.android.e2e.Model.hold
import fr.louissaglio.kimi.android.e2e.Model.httpError
import fr.louissaglio.kimi.android.e2e.Model.say
import fr.louissaglio.kimi.android.e2e.Model.think
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The conversation itself: what a reply looks like, history, copying, steering, live turns. */
@RunWith(AndroidJUnit4::class)
class ChatTest : E2eTest() {

    @Test
    fun theSessionTitleShowsInTheTopBar() {
        openNewSession(title = "Title $marker")

        waitForText("Title $marker")
    }

    @Test
    fun markdownRendersWithoutItsSyntax() {
        Bench.script(
            marker,
            say("# Heading $marker\n\nSome **bold** words.\n\n- first item\n- second item\n\n```\nblock line\n```\n"),
        )
        openNewSession()

        send("$marker format something")

        waitForText("Heading $marker")
        waitForText("second item")
        waitForText("block line")
        assertFalse("raw heading syntax shown", isShown("# Heading"))
        assertFalse("raw bold syntax shown", isShown("**bold**"))
        assertFalse("raw fence shown", isShown("```"))
    }

    @Test
    fun thinkingShowsApartFromTheAnswer() {
        Bench.script(marker, think("Pondering $marker", "The considered answer"))
        openNewSession()

        send("$marker think first")

        waitForText("Pondering $marker")
        waitForText("The considered answer")
        assertFalse(isShown("Pondering $marker The considered answer"))
    }

    @Test
    fun olderHistoryPagesInWhenScrollingUp() {
        for (i in 1..3) Bench.script("$marker-$i", say("Answer number $i"))
        val id = Bench.createSession(prompts = (1..3).map { "$marker-$it question" })
        App.openSession(id)
        waitForText("Answer number 3")

        compose.waitUntil(TIMEOUT_MS) {
            if (!isShown("$marker-1 question")) {
                compose.onAllNodes(hasScrollAction()).onFirst().performTouchInput { swipeDown() }
            }
            isShown("$marker-1 question")
        }
        waitForText("Answer number 1")
    }

    @Test
    fun anAnswerCanBeCopied() {
        Bench.script(marker, say("Copy **this** answer"))
        openNewSession()
        send("$marker say something")
        waitForText("this answer")

        firstNodeWithText("this answer").performTouchInput { longClick() }
        compose.onNodeWithText("Copy").performClick()

        waitForText("✓ Copied")
        assertEquals("Copy **this** answer", clipboard())
    }

    @Test
    fun aPromptCanBeCopied() {
        Bench.script(marker, say("Fine"))
        openNewSession()
        send("$marker copy me")
        waitForText("Fine")

        firstNodeWithText("$marker copy me").performTouchInput { longClick() }
        compose.onNodeWithText("Copy").performClick()

        waitForText("✓ Copied")
        assertEquals("$marker copy me", clipboard())
    }

    @Test
    fun aPromptSentDuringATurnSteersIt() {
        val hold = "$marker-hold"
        Bench.script(marker, hold(hold, after = 1, step = say("Working on it", " still working")), say("Steered as asked"))
        openNewSession()
        send("$marker start working")
        Bench.awaitHold(hold)
        waitForText("Working on it")

        compose.onNodeWithContentDescription("Message input").performTextReplacement("$marker change course")
        compose.onNodeWithText("Steer").performClick()
        Bench.releaseHold(hold)

        waitForText("Steered as asked")
        val steered = Bench.requests(marker).any { request -> request.userTexts.any { it.contains("$marker change course") } }
        assertTrue("the steer never reached the model", steered)
    }

    @Test
    fun theActivityLineFollowsTheTurn() {
        val hold = "$marker-hold"
        Bench.script(marker, hold(hold, after = 1, step = say("Partial", " and done")))
        openNewSession()

        send("$marker take your time")
        Bench.awaitHold(hold)

        waitForText("Thinking…")
        Bench.releaseHold(hold)
        waitForText("Partial and done")
        waitUntilGone("Thinking…")
    }

    @Test
    fun aRetriedModelCallSurfacesThenTheTurnCompletes() {
        val hold = "$marker-hold"
        Bench.script(marker, httpError(503), hold(hold, after = 0, step = say("Recovered after a retry")))
        openNewSession()

        send("$marker flaky model")

        // The notice shows from the failure through the retry, held here until seen.
        waitForText("retrying", timeoutMs = 30_000)
        Bench.awaitHold(hold)
        Bench.releaseHold(hold)
        waitForText("Recovered after a retry")
    }

    @Test
    fun aTurnFromAnotherClientStreamsInLive() {
        val hold = "$marker-hold"
        Bench.script(marker, hold(hold, after = 1, step = say("Live from ", "elsewhere")))
        val id = openNewSession()

        Bench.sendPrompt(id, "$marker sent from the web")

        waitForText("$marker sent from the web")
        Bench.awaitHold(hold)
        waitForText("Live from")
        Bench.releaseHold(hold)
        waitForText("Live from elsewhere")
    }

    @Test
    fun aForkFromTheChatOpensWithTheHistory() {
        Bench.script(marker, say("Before the fork"))
        openNewSession("Source $marker", "$marker first question")
        waitForText("Before the fork")

        compose.onNodeWithContentDescription("Session options").performClick()
        compose.onNodeWithText("Fork session").performClick()

        // The chat moves into the fork (ticket 127), history and all.
        waitForText("Fork: Source $marker")
        waitForText("Before the fork")
        waitForDescription("Message input")
    }

    private fun clipboard(): String {
        var text = ""
        val activity = App.activity
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val manager = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            text = manager.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        }
        return text
    }
}
