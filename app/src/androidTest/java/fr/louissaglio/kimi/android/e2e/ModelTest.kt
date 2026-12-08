package fr.louissaglio.kimi.android.e2e

import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.louissaglio.kimi.android.e2e.Model.bash
import fr.louissaglio.kimi.android.e2e.Model.hold
import fr.louissaglio.kimi.android.e2e.Model.httpError
import fr.louissaglio.kimi.android.e2e.Model.say
import fr.louissaglio.kimi.android.e2e.Model.withUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    /** A fresh session's thinking is `off`, which the thinking model does not list. */
    @Test
    fun aSwitchedModelRunsWithTheEffortItsChipShows() {
        Bench.script(marker, say("Answered with the default effort"))
        openNewSession()

        openModelSheet()
        compose.onAllNodes(hasText("Testkit Thinking") and hasClickAction()).onFirst().performClick()
        waitForDescription("Model: Testkit Thinking", substring = true)
        pressBack()
        waitForDescription("effort low", substring = true)

        send("$marker no effort picked")

        waitForText("Answered with the default effort")
        val request = Bench.requests(marker).first()
        assertEquals("testkit-think-model", request.model)
        assertTrue("effort not sent: ${request.options}", request.options.toString().contains("low"))
    }

    /** The bench's managed-services stub serves a `model_switch_confirm` rule for a switch
     * to the thinking model in a session that has a message. */
    @Test
    fun aModelSwitchThePolicyNamesWaitsForAConfirmation() {
        Bench.script(marker, say("An earlier answer"), say("Answered after the switch"))
        openNewSession(null, "$marker start")
        waitForText("An earlier answer")

        openModelSheet()
        compose.onAllNodes(hasText("Testkit Thinking") and hasClickAction()).onFirst().performClick()

        waitForText("Switching to Testkit Thinking in this session may affect output quality")
        waitForText("Testkit Thinking consumes about 2x the tokens")
        assertTrue(
            "switched before the confirmation",
            compose.onAllNodes(hasContentDescription("Model: Testkit Thinking", substring = true))
                .fetchSemanticsNodes().isEmpty(),
        )
        compose.onNodeWithText("Continue").performClick()
        waitForDescription("Model: Testkit Thinking", substring = true)
        pressBack()

        send("$marker after the switch")

        waitForText("Answered after the switch")
        assertEquals("testkit-think-model", Bench.requests(marker).last().model)
    }

    /** The bench's `effort_switch_confirm` asks for a confirmation of any effort change
     * in a session that has a message. */
    @Test
    fun anEffortChangeShowsThePolicysHintFirst() {
        Bench.script(marker, say("A first answer"), say("Answered with more effort"))
        openNewSession()
        openModelSheet()
        compose.onAllNodes(hasText("Testkit Thinking") and hasClickAction()).onFirst().performClick()
        waitForDescription("Model: Testkit Thinking", substring = true)
        pressBack()
        send("$marker start")
        waitForText("A first answer")

        openModelSheet()
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasText("high") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodes(hasText("high") and hasClickAction()).onFirst().performClick()

        waitForText("Switching thinking effort may invalidate the current prompt cache")
        waitForText("low → high")
        assertTrue(
            "applied before the confirmation",
            compose.onAllNodes(hasContentDescription("effort high", substring = true)).fetchSemanticsNodes().isEmpty(),
        )
        compose.onNodeWithText("Continue").performClick()
        compose.waitForIdle()
        pressBack()
        waitForDescription("effort high", substring = true)

        send("$marker think harder")

        waitForText("Answered with more effort")
        val before = Bench.requests(marker).first()
        assertTrue("dialog's effort not run: ${before.options}", before.options.toString().contains("low"))
        val request = Bench.requests(marker).last()
        assertTrue("effort not sent: ${request.options}", request.options.toString().contains("high"))
    }

    @Test
    fun aModelPickedJustBeforeLeavingStaysWithTheSession() {
        val id = openNewSession()

        openModelSheet()
        compose.onAllNodes(hasText("Testkit Thinking") and hasClickAction()).onFirst().performClick()
        waitForDescription("Model: Testkit Thinking", substring = true)
        App.openSessionList()
        App.openSession(id)

        waitForDescription("Model: Testkit Thinking", substring = true)
    }

    @Test
    fun aPickReachesTheSessionBeforeAnyMessage() {
        val id = openNewSession()

        openModelSheet()
        compose.onAllNodes(hasText("Testkit Thinking") and hasClickAction()).onFirst().performClick()
        waitForDescription("Model: Testkit Thinking", substring = true)
        openModelSheet()
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasText("high") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodes(hasText("high") and hasClickAction()).onFirst().performClick()
        compose.waitForIdle()
        pressBack()
        waitForDescription("effort high", substring = true)
        App.openSessionList()

        // Read as another client opening the session would, while no prompt was sent.
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        var settings = Bench.agentSettings(id)
        while ((settings.model != "testkit-think" || settings.thinking != "high") && SystemClock.elapsedRealtime() < deadline) {
            Thread.sleep(200)
            settings = Bench.agentSettings(id)
        }
        assertEquals("testkit-think", settings.model)
        assertEquals("high", settings.thinking)
    }

    @Test
    fun aPickTheServerNeverGetsGoesBackToTheSessionsModel() {
        val id = openNewSession()

        openModelSheet()
        Bench.refuseRequests("POST", "/sessions/$id/profile")
        try {
            compose.onAllNodes(hasText("Testkit Thinking") and hasClickAction()).onFirst().performClick()
            waitForText("Could not change the model")
        } finally {
            Bench.passAnswers()
        }

        waitForDescription("Model: testkit-model", substring = true)
        assertEquals("testkit", Bench.agentSettings(id).model)
    }

    /** The server keeps the session's alias after it left the config and warns on every
     * subscribe; a prompt naming the alias would be refused. */
    @Test
    fun aSessionWhoseModelWasRemovedFallsBackToTheDefault() {
        Bench.script(marker, say("Answered by the thinking model"), say("Answered by the default model"))
        val id = openNewSession()
        openModelSheet()
        compose.onAllNodes(hasText("Testkit Thinking") and hasClickAction()).onFirst().performClick()
        waitForDescription("Model: Testkit Thinking", substring = true)
        pressBack()
        send("$marker first")
        waitForText("Answered by the thinking model")
        assertEquals("testkit-think-model", Bench.requests(marker).last().model)

        App.openSessionList()
        val left = SystemClock.elapsedRealtime()
        try {
            Bench.restartServer(removeModels = listOf("testkit-think"))
            // Past the few seconds the connection outlives its last screen: the return
            // opens a new one, whose subscribe brings the notice.
            Thread.sleep((6_000 - (SystemClock.elapsedRealtime() - left)).coerceAtLeast(0))
            App.openSession(id)

            waitForText("testkit-think", substring = false)
            waitForDescription("Model: testkit-model", substring = true)
            send("$marker second")
            waitForText("Answered by the default model")
            assertEquals("testkit-model", Bench.requests(marker).last().model)
        } finally {
            Bench.restartServer()
        }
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
    fun anOpenedSessionShowsItsContextFillBeforeAnyPrompt() {
        Bench.script(marker, withUsage(input = 70_000, output = 2_000, step = say("An earlier big context")))
        val id = Bench.createSession(prompts = listOf("$marker fill the context"))

        App.openSession(id)

        waitForText("An earlier big context")
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasContentDescription("Context usage: 72k of 262.1k tokens", substring = true))
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun theContextDialogListsWhatFillsTheContextLargestFirst() {
        Bench.script(marker, bash("echo plain"), withUsage(input = 30_000, output = 500, step = say("Listed the files")))
        openNewSession()

        send("$marker run a tool")
        waitForText("Listed the files")
        openContextDetails()

        val labels = listOf("System prompt", "Tool definitions", "Your messages", "Tool results")
        compose.waitUntil(TIMEOUT_MS) { breakdownRows().map { it.first }.containsAll(labels) }
        val tokens = breakdownRows().map { it.second }
        assertEquals("rows largest first: ${breakdownRows()}", tokens.sortedDescending(), tokens)
    }

    @Test
    fun aSecondSessionsContextDialogNeverShowsTheFirstSessionsRows() {
        Bench.script(marker, bash("echo plain"), withUsage(input = 30_000, output = 500, step = say("First session done")))
        Bench.script("$marker-second", withUsage(input = 40_000, output = 500, step = say("Second session done")))
        val first = Bench.createSession(prompts = listOf("$marker run a tool"))
        val second = Bench.createSession(prompts = listOf("$marker-second just answer"))

        App.openSession(first)
        waitForText("First session done")
        openContextDetails()
        waitForText("Tool results")
        compose.onNodeWithText("OK").performClick()

        App.openSession(second)
        waitForText("Second session done")
        openContextDetails()
        assertFalse(isShown("Tool results"))
        waitForText("Your messages")
        assertFalse(isShown("Tool results"))
    }

    @Test
    fun compactingTheSessionOpensItsSummary() {
        Bench.script(marker, say("Some history to compact"), hold("$marker-summary", 0, say("Summary of $marker so far")))
        openNewSession()
        send("$marker build some history")
        waitForText("Some history to compact")

        compactFromTheMenu()

        Bench.awaitHold("$marker-summary")
        waitForText("Compacting context…")
        Bench.releaseHold("$marker-summary")
        waitForText("Context compacted", substring = false)
        waitUntilGone("Compacting context…")
        waitForDescription("Open compaction summary")
        compose.onNodeWithContentDescription("Open compaction summary").performClick()
        waitForText("Summary of $marker so far")
    }

    @Test
    fun aSessionCompactedBeforeItOpenedShowsItsSummary() {
        Bench.script(marker, say("History from before"), say("Summary of $marker from before"))
        val id = Bench.createSession(prompts = listOf("$marker build some history"))
        Bench.compact(id)

        App.openSession(id)

        waitForDescription("Open compaction summary")
        // The divider carries the server's counters.
        waitForText("tokens)")
        // The snackbar is for a compaction that ends while the chat is open.
        assertFalse(isShown("Context compacted", exact = true))
        compose.onNodeWithContentDescription("Open compaction summary").performClick()
        waitForText("Summary of $marker from before")
    }

    @Test
    fun compactingASessionWithoutAMessageShowsTheServersRefusal() {
        openNewSession()

        compactFromTheMenu()

        waitForText("No messages to compact in current history.")
        assertFalse(isShown("Compacting context…"))
    }

    @Test
    fun aCompactionThatFailsLeavesAFailedRowAndNoDivider() {
        Bench.script(marker, say("History to compact"), hold("$marker-summary", 0, httpError(400)))
        val id = openNewSession(null, "$marker build some history")
        waitForText("History to compact")

        compactFromTheMenu()

        Bench.awaitHold("$marker-summary")
        waitForText("Compacting context…")
        Bench.releaseHold("$marker-summary")
        waitForText("Context compaction did not finish")
        waitForFailedCompactionRow()
        waitUntilGone("Compacting context…")
        assertEquals(1, compose.onAllNodesWithText("Context compaction did not finish", substring = true).fetchSemanticsNodes().size)
        assertNoCompactionDivider()

        App.openSessionList()
        App.openSession(id)

        waitForText("History to compact")
        waitForFailedCompactionRow()
        assertNoCompactionDivider()
        val reply = firstNodeWithText("History to compact").fetchSemanticsNode().boundsInRoot.top
        val failed = compose.onNode(failedCompactionRow).fetchSemanticsNode().boundsInRoot.top
        assertTrue("the failed compaction row shows after the reply", failed > reply)
    }

    private val failedCompactionRow = hasText("Context compaction failed") and hasText("testkit error 400", substring = true)

    private fun waitForFailedCompactionRow() {
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(failedCompactionRow).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun assertNoCompactionDivider() {
        assertFalse(isShown("Context compacted"))
        assertTrue(compose.onAllNodesWithContentDescription("Open compaction summary").fetchSemanticsNodes().isEmpty())
    }

    private fun openContextDetails() {
        waitForDescription("Context usage:", substring = true)
        compose.onNode(hasContentDescription("Context usage:", substring = true) and hasClickAction()).performClick()
        waitForText("Context usage", substring = false)
    }

    /** The context dialog's breakdown rows, top to bottom: label → token count. */
    private fun breakdownRows(): List<Pair<String, Double>> =
        compose.onAllNodes(hasText(" tokens · ", substring = true)).fetchSemanticsNodes()
            .mapNotNull { node ->
                val texts = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
                val count = texts.firstNotNullOfOrNull { BREAKDOWN_COUNT.find(it) } ?: return@mapNotNull null
                val label = texts.firstOrNull { BREAKDOWN_COUNT.find(it) == null } ?: return@mapNotNull null
                val (number, unit) = count.destructured
                val scale = when (unit) { "k" -> 1e3; "M" -> 1e6; else -> 1.0 }
                Triple(node.boundsInRoot.top, label, number.toDouble() * scale)
            }
            .sortedBy { it.first }
            .map { it.second to it.third }

    private fun compactFromTheMenu() {
        compose.onNodeWithContentDescription("Session options").performClick()
        compose.onNodeWithText("Compact session").performClick()
    }

    private fun openModelSheet() {
        waitForDescription("Model:", substring = true)
        compose.onAllNodes(hasContentDescription("Model:", substring = true)).onFirst().performClick()
    }

    private companion object {
        val BREAKDOWN_COUNT = Regex("""^([\d.]+)([kM]?) tokens · """)
    }
}
