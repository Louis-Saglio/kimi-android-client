package fr.louissaglio.kimi.android.e2e

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.louissaglio.kimi.android.e2e.Model.bash
import fr.louissaglio.kimi.android.e2e.Model.hold
import fr.louissaglio.kimi.android.e2e.Model.say
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/** One prompt, one turn: the reply, a tool call that needs approval, stopping a turn
 * and continuing it. */
@RunWith(AndroidJUnit4::class)
class TurnTest : E2eTest() {

    @Test
    fun theReplyStreamsIntoTheChat() {
        Bench.script(marker, say("Hello ", "from the fake model"))
        openNewSession()

        send("$marker say hello")

        waitForText("Hello from the fake model")
    }

    @Test
    fun aToolCallRunsOnceAllowed() {
        Bench.script(marker, bash("echo $marker-ran-\$((40 + 2))"), say("The command ran"))
        openNewSession()

        send("$marker run a command")

        waitForText("Allow")
        compose.onNodeWithText("Allow").performClick()
        waitForText("The command ran")
    }

    @Test
    fun stopEndsTheRunningTurn() {
        val hold = "$marker-hold"
        Bench.script(marker, hold(hold, after = 1, step = say("Partial answer", " that never ends")))
        openNewSession()

        send("$marker start a long answer")
        Bench.awaitHold(hold)
        waitForText("Partial answer")

        compose.onNodeWithContentDescription("Stop").performClick()

        eventually { Bench.requestStates(marker) == listOf("aborted") }
        waitForDescription("Send")
        waitForText("Cancelled") // the turn's end says why it stopped
        assertFalse(isShown("that never ends"))
    }

    @Test
    fun aStoppedTurnContinuesWithoutANewPrompt() {
        val hold = "$marker-hold"
        val prompt = "$marker start a long answer"
        Bench.script(
            marker,
            hold(hold, after = 1, step = say("Partial answer", " that never ends")),
            say("Picked up where it stopped"),
        )
        openNewSession()
        send(prompt)
        Bench.awaitHold(hold)
        waitForText("Partial answer")
        compose.onNodeWithContentDescription("Stop").performClick()
        waitForText("Cancelled")

        waitForNode(continueAction and isEnabled())
        val promptNodes = compose.onAllNodesWithText(prompt).fetchSemanticsNodes().size
        compose.onNode(continueAction).performClick()

        waitForText("Picked up where it stopped")
        eventually { Bench.requestStates(marker) == listOf("aborted", "finished") }
        // The server resumes the turn with a hidden reminder, which the bench strips.
        assertEquals(emptyList<String>(), Bench.requests(marker)[1].userTexts)
        assertEquals(promptNodes, compose.onAllNodesWithText(prompt).fetchSemanticsNodes().size)
        assertFalse(isShown("Continue the interrupted work"))
        waitUntilGone("Cancelled")
        assertFalse(isShown(continueAction))
    }

    @Test
    fun aCompletedTurnOffersNoContinue() {
        Bench.script(marker, say("All done"))
        openNewSession(null, "$marker say it is done")

        waitForText("All done")
        assertFalse(isShown(continueAction))
    }

    @Test
    fun aTurnStoppedElsewhereOffersContinueWhenOpened() {
        val hold = "$marker-hold"
        Bench.script(
            marker,
            hold(hold, after = 1, step = say("Partial answer", " that never ends")),
            say("Resumed from the phone"),
        )
        val id = Bench.createSession()
        Bench.sendPrompt(id, "$marker start a long answer")
        Bench.awaitHold(hold)
        Bench.sessionAction(id, "cancel")
        eventually { Bench.requestStates(marker) == listOf("aborted") }

        App.openSession(id)

        waitForText("Cancelled")
        waitForNode(continueAction and isEnabled())
        compose.onNode(continueAction).performClick()
        waitForText("Resumed from the phone")
    }

    private val continueAction: SemanticsMatcher = hasText("Continue") and hasClickAction()

    private fun waitForNode(matcher: SemanticsMatcher) {
        compose.waitUntil(TIMEOUT_MS) { isShown(matcher) }
    }

    private fun isShown(matcher: SemanticsMatcher): Boolean =
        compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
}
