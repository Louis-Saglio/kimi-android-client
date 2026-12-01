package fr.louissaglio.kimi.android.e2e

import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.louissaglio.kimi.android.e2e.Model.bash
import fr.louissaglio.kimi.android.e2e.Model.hold
import fr.louissaglio.kimi.android.e2e.Model.say
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/** One prompt, one turn: the reply, a tool call that needs approval, stopping a turn. */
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
}
