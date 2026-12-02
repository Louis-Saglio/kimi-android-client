package fr.louissaglio.kimi.android.e2e

import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.louissaglio.kimi.android.e2e.Model.bash
import fr.louissaglio.kimi.android.e2e.Model.call
import fr.louissaglio.kimi.android.e2e.Model.hold
import fr.louissaglio.kimi.android.e2e.Model.reply
import fr.louissaglio.kimi.android.e2e.Model.say
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Tool calls that need the user's approval, and the permission modes that decide which do. */
@RunWith(AndroidJUnit4::class)
class ApprovalTest : E2eTest() {

    @Test
    fun aDeniedCommandDoesNotRun() {
        Bench.script(marker, bash(RAN_COMMAND), say("Understood, not running it"))
        openNewSession()

        send("$marker run a command")
        waitForText("Deny")
        compose.onNodeWithText("Deny").performClick()

        waitForText("Understood, not running it")
        val result = Bench.requests(marker)[1].toolResult
        assertTrue("no tool result reached the model", result != null)
        assertFalse("the command ran: $result", result!!.contains(RAN_OUTPUT))
    }

    @Test
    fun aDenialsMessageReachesTheModel() {
        val message = "Use printf instead, $marker"
        Bench.script(marker, bash(RAN_COMMAND), say("Understood, using printf"))
        openNewSession()

        send("$marker run a command")
        waitForText("Deny with message…")
        compose.onNodeWithText("Deny with message…").performClick()
        compose.onAllNodes(hasSetTextAction()).filterToOne(hasText("Message to Kimi"))
            .performTextReplacement(message)
        hideKeyboard()
        compose.onNodeWithText("Deny").performClick()

        waitForText("Understood, using printf")
        val result = Bench.requests(marker)[1].toolResult.orEmpty()
        assertTrue("the message did not reach the model: $result", result.contains(message))
        assertFalse("the command ran: $result", result.contains(RAN_OUTPUT))
    }

    /** The server remembers a `Bash` approval for the session as the exact command. */
    @Test
    fun aCommandAllowedForTheSessionRunsAgainWithoutAsking() {
        Bench.script(marker, bash(RAN_COMMAND), say("Ran it once"))
        Bench.script("$marker-again", bash(RAN_COMMAND), say("Ran it again"))
        openNewSession()

        send("$marker run a command")
        waitForText("Allow for this session")
        compose.onNodeWithText("Allow for this session").performClick()
        waitForText("Ran it once")
        waitUntilGone("Permission request")

        // A card would hold the turn: the reply only comes once the command ran unasked.
        send("$marker-again run it again")
        waitForText("Ran it again")
        assertFalse(isShown("Permission request"))
        assertTrue(Bench.requests("$marker-again")[1].toolResult.orEmpty().contains(RAN_OUTPUT))
    }

    @Test
    fun anApprovalLeftWaitingElsewhereShowsWhenTheSessionOpens() {
        Bench.script(marker, bash(RAN_COMMAND), say("Ran once allowed"))
        val id = Bench.createSession()
        Bench.sendPrompt(id, "$marker run a command")
        Bench.awaitApproval(id)

        App.openSession(id)
        // A command waiting for approval shows twice: its row and the card.
        compose.waitUntil(TIMEOUT_MS) { countText(RAN_COMMAND) == 2 }
        compose.onNodeWithText("Allow").performClick()

        waitForText("Ran once allowed")
        waitUntilGone("Permission request")
        assertTrue(Bench.requests(marker)[1].toolResult.orEmpty().contains(RAN_OUTPUT))
    }

    @Test
    fun anApprovalAnsweredElsewhereWhileTheAppIsAwayIsGoneOnReturn() {
        Bench.script(marker, bash(RAN_COMMAND), say("Ran on the other client's word"))
        val id = openNewSession()
        send("$marker run a command")
        waitForText("Permission request")

        App.goHome()
        // Past the few seconds the connection outlives its last screen: the answer's
        // `ended` frame reaches no connection of the app, and the return opens a new one.
        Thread.sleep(6_000)
        Bench.answerApproval(id)
        eventually { Bench.requestStates(marker).count { it == "finished" } == 2 }
        App.bringBack()

        waitForText("Ran on the other client's word")
        waitUntilGone("Permission request")
        assertTrue(Bench.requests(marker)[1].toolResult.orEmpty().contains(RAN_OUTPUT))
    }

    @Test
    fun stoppingTheTurnClosesTheApprovalCardAndTheCommandDoesNotRun() {
        Bench.script(marker, bash(RAN_COMMAND), say("The command ran anyway"))
        Bench.script("$marker-after", say("Back after the stop"))
        openNewSession()

        send("$marker run a command")
        waitForText("Allow")
        compose.onNodeWithContentDescription("Stop").performClick()

        waitUntilGone("Allow")
        waitForDescription("Send")
        waitForText("Cancelled")
        assertFalse(isShown("The command ran anyway"))

        // The next turn's request carries the stopped call's result: the command never ran.
        send("$marker-after go on")
        waitForText("Back after the stop")
        val results = Bench.requests("$marker-after").mapNotNull { it.toolResult }
        assertTrue("no request carries the stopped call's result", results.isNotEmpty())
        assertFalse("the command ran: $results", results.any { it.contains(RAN_OUTPUT) })
        assertFalse(isShown(RAN_OUTPUT))
    }

    /** Both calls wait for approval at once on the server; the app shows one card at a time. */
    @Test
    fun parallelToolCallsAskOneAfterTheOther() {
        val first = "echo $marker-first-\$((1 + 1))"
        val second = "echo $marker-second-\$((2 + 2))"
        Bench.script(marker, reply(bash(first), bash(second)), say("Both commands ran"))
        openNewSession()

        send("$marker run two commands")

        // A command waiting for approval shows twice: its row and the card.
        compose.waitUntil(TIMEOUT_MS) { countText(first) == 2 }
        compose.onNodeWithText("Allow").performClick()
        compose.waitUntil(TIMEOUT_MS) { countText(second) == 2 }
        compose.onNodeWithText("Allow").performClick()
        waitForText("Both commands ran")
    }

    @Test
    fun aPlanReviewShowsThePlanAndApprovingItEndsPlanning() {
        val hold = "$marker-hold"
        // A read-only look first, so the turn goes on to the scripted planning steps.
        Bench.script(marker, hold(hold, after = 0, step = call("Glob", "pattern" to "*")))
        val id = Bench.createSession(planMode = true)
        App.openSession(id)
        waitForDescription("Message input")
        send("$marker plan the work")

        // The plan file's path is only known once the server has briefed the model.
        Bench.awaitHold(hold)
        val planFile = checkNotNull(Bench.requests(marker).first().planFile) { "no plan file in plan mode" }
        Bench.script(
            marker,
            call("Write", "path" to planFile, "content" to "# Plan $marker\n\n1. First step\n2. Second step\n"),
            call("ExitPlanMode"),
            say("Plan approved, starting"),
        )
        Bench.releaseHold(hold)

        waitForText("Plan $marker")
        waitForText("Second step")
        compose.onNodeWithText("Allow").performClick()
        waitForText("Plan approved, starting")
    }

    @Test
    fun neverAskRunsCommandsWithoutAsking() {
        Bench.script(marker, bash(RAN_COMMAND), say("Ran without asking"))
        openNewSession()

        chooseMode("Never Ask")
        send("$marker run a command")

        waitForText("Ran without asking")
        assertFalse(isShown("Permission request"))
        assertTrue(Bench.requests(marker)[1].toolResult.orEmpty().contains(RAN_OUTPUT))
    }

    @Test
    fun thePermissionModeStaysWithTheSession() {
        val id = openNewSession()
        chooseMode("Never Ask")

        App.openSessionList()
        App.openSession(id)

        waitForDescription("Permission mode: Never Ask")
    }

    private fun countText(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().size

    private fun chooseMode(label: String) {
        // The chip appears once the session's state has loaded.
        waitForDescription("Permission mode:", substring = true)
        compose.onNodeWithContentDescription("Permission mode:", substring = true).performClick()
        waitForText(label)
        compose.onNodeWithText(label).performClick()
        waitForDescription("Permission mode: $label")
    }

    private companion object {
        // The output differs from the command's text, so a tool result that merely
        // quotes the command is not mistaken for one where it ran.
        const val RAN_COMMAND = "echo ran-\$((40 + 2))"
        const val RAN_OUTPUT = "ran-42"
    }
}
