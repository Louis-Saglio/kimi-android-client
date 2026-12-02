package fr.louissaglio.kimi.android.e2e

import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import fr.louissaglio.kimi.android.e2e.Model.call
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
        // The subscribe's `turns` frame holds the latest 10 turns: the first two only
        // come from an older page. The title keeps the first prompt out of the top bar.
        val turns = 12
        for (i in 1..turns) Bench.script("$marker-$i", say("Answer number $i done"))
        val id = Bench.createSession(title = "Paging $marker", prompts = (1..turns).map { "$marker-$it question" })
        App.openSession(id)
        waitForText("Answer number $turns done")

        compose.waitUntil(TIMEOUT_MS) {
            if (!isShown("$marker-1 question")) {
                compose.onAllNodes(hasScrollAction()).onFirst().performTouchInput { swipeDown() }
            }
            isShown("$marker-1 question")
        }
        waitForText("Answer number 1 done")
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
        waitForText("Copy")
        // Only a queued prompt can be withdrawn.
        assertFalse(isShown("Cancel", exact = true))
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
    fun aSteerSentWhileACommandRunsLandsAfterItsResult() {
        val go = "go-$marker"
        val steer = "$marker-steer change course"
        Bench.script(
            marker,
            call(
                "Bash",
                "command" to "echo first-\$((40 + 2)); while [ ! -d ../$go ]; do sleep 0.1; done; echo second-\$((50 + 5))",
                "description" to "Gated $marker",
            ),
            say("The command ran alone"),
        )
        Bench.script("$marker-steer", say("Steered after the command"))
        openNewSession(permissionMode = NEVER_ASK)
        send("$marker run something long")
        waitForText("first-42")

        compose.onNodeWithContentDescription("Message input").performTextReplacement(steer)
        compose.onNodeWithText("Steer").performClick()
        // The server answers the steer only once the command ends: meanwhile it waits as
        // a bubble and the composer is free.
        waitForText(STEER_WAITING)
        waitUntilComposerLetsGoOf(steer)
        assertEquals(1, compose.onAllNodesWithText(steer).fetchSemanticsNodes().size)
        Thread.sleep(1_000)
        assertTrue("the steer stopped waiting before the command ended", isShown(STEER_WAITING))
        assertFalse("the steer ran before the command ended", isShown("Steered after the command"))
        Bench.createDirectory(go)

        waitForText("Steered after the command")
        waitUntilGone(STEER_WAITING)
        assertEquals(1, compose.onAllNodesWithText(steer).fetchSemanticsNodes().size)
        assertFalse(isShown("The command ran alone"))
        val command = firstNodeWithText("Gated $marker").fetchSemanticsNode().boundsInRoot.top
        val bubble = firstNodeWithText(steer).fetchSemanticsNode().boundsInRoot.top
        val reply = firstNodeWithText("Steered after the command").fetchSemanticsNode().boundsInRoot.top
        assertTrue("the steer shows above its command", command < bubble)
        assertTrue("the reply shows above the steer", bubble < reply)
        val steered = Bench.requests("$marker-steer").single()
        assertTrue("the steer reached the model without the command's result", steered.toolResult.orEmpty().contains("second-55"))
        assertTrue("the steer never reached the model", steered.userTexts.any { it.contains(steer) })
    }

    @Test
    fun aSteerWhoseAnswerIsLostIsRetriedWithoutASecondTurn() {
        val hold = "$marker-hold"
        val steer = "$marker-steer answer lost on the way back"
        Bench.script(marker, hold(hold, after = 1, step = say("Working on it", " still working")))
        // A second turn for the same text would get the second reply.
        Bench.script("$marker-steer", say("Reply to the one steer"), say("Reply to a duplicate"))
        val id = openNewSession()
        send("$marker start working")
        Bench.awaitHold(hold)
        waitForText("Working on it")

        compose.onNodeWithContentDescription("Message input").performTextReplacement(steer)
        Bench.dropAnswers("POST", "/sessions/$id/steer")
        var dropped = 0
        try {
            compose.onNodeWithText("Steer").performClick()
            waitUntilComposerLetsGoOf(steer)
            waitForText("Reply to the one steer")
            compose.waitUntil(TIMEOUT_MS) { Bench.droppedAnswers() > 0 }
        } finally {
            dropped = Bench.passAnswers()
        }
        Log.i("E2E", "answers dropped: $dropped")
        assertTrue("the bench dropped no answer", dropped > 0)

        // The steer landed, so its lost answer is no failure; only a failure that arrives
        // before the steer's user message offers Retry, which then repeats it harmlessly.
        Thread.sleep(1_000)
        if (isShown("Retry", exact = true)) {
            Log.i("E2E", "the failure arrived before the steer's user message")
            compose.onNodeWithText("Retry").performClick()
        }
        waitUntilComposerLetsGoOf(steer)
        Bench.releaseHold(hold)
        waitUntilNoDescription("Stop")
        Thread.sleep(1_000)
        assertEquals(1, compose.onAllNodesWithText(steer, substring = true).fetchSemanticsNodes().size)
        assertFalse(isShown("Reply to a duplicate"))
        assertEquals(1, Bench.requests("$marker-steer").count { request -> request.userTexts.any { it.contains(steer) } })
    }

    @Test
    fun aSteerThatFailsGoesBackToTheComposer() {
        val hold = "$marker-hold"
        val steer = "$marker-steer refused on the way out"
        Bench.script(marker, hold(hold, after = 1, step = say("Working on it", " still working")))
        Bench.script("$marker-steer", say("Reply to the steer"))
        val id = openNewSession()
        send("$marker start working")
        Bench.awaitHold(hold)
        waitForText("Working on it")

        compose.onNodeWithContentDescription("Message input").performTextReplacement(steer)
        Bench.refuseRequests("POST", "/sessions/$id/steer")
        try {
            compose.onNodeWithText("Steer").performClick()
            waitForText("Retry", substring = false)
        } finally {
            Bench.passAnswers()
        }
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasContentDescription("Message input") and hasText(steer)).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals("the failed steer kept its bubble", 1, compose.onAllNodesWithText(steer).fetchSemanticsNodes().size)
        assertFalse(isShown(STEER_WAITING))
        assertTrue("the failed steer reached the model", Bench.requests("$marker-steer").isEmpty())

        compose.onNodeWithText("Retry").performClick()
        waitUntilComposerLetsGoOf(steer)
        waitForText("Reply to the steer")
        Bench.releaseHold(hold)
        waitUntilNoDescription("Stop")
        assertEquals(1, compose.onAllNodesWithText(steer).fetchSemanticsNodes().size)
        assertEquals(1, Bench.requests("$marker-steer").count { request -> request.userTexts.any { it.contains(steer) } })
    }

    private fun waitUntilComposerLetsGoOf(text: String) {
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasContentDescription("Message input") and hasText(text)).fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun aSteeredTurnKeepsTheComposerWorkingUntilTheNextTurnReplies() {
        val hold = "$marker-hold"
        // The steered reply is held too: its turn still runs when its first words show.
        val steered = "$marker-steered"
        Bench.script(
            marker,
            hold(hold, after = 1, step = say("Working on it", " still working")),
            hold(steered, after = 1, step = say("Steered as", " asked")),
        )
        openNewSession()
        send("$marker start working")
        Bench.awaitHold(hold)
        waitForText("Working on it")

        compose.onNodeWithContentDescription("Message input").performTextReplacement("$marker change course")
        compose.onNodeWithText("Steer").performClick()
        // Frame by frame: the steered turn's end and the next turn's start arrive
        // within a millisecond, far less than a poll between two composed frames.
        compose.mainClock.autoAdvance = false
        try {
            Bench.releaseHold(hold)
            val deadline = System.currentTimeMillis() + TIMEOUT_MS
            while (!isShown("Steered as")) {
                assertFalse("the composer offered Send between the two turns", isDescriptionShown("Send"))
                check(System.currentTimeMillis() < deadline) { "the steered reply never showed" }
                compose.mainClock.advanceTimeByFrame()
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        Bench.releaseHold(steered)
        waitForText("Steered as asked")
        waitForDescription("Send")
    }

    @Test
    fun aSendWhoseAnswerIsLostIsRetriedWithoutASecondTurn() {
        val prompt = "$marker answer lost on the way back"
        // A second turn for the same text would get the second reply.
        Bench.script(marker, say("Reply to the one prompt"), say("Reply to a duplicate"))
        val id = openNewSession()
        compose.onNodeWithContentDescription("Message input").performTextReplacement(prompt)
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasContentDescription("Send") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }

        Bench.dropAnswers("POST", "/sessions/$id/prompts")
        var dropped = 0
        try {
            compose.onNodeWithContentDescription("Send").performClick()
            waitForText("Retry", substring = false)
        } finally {
            dropped = Bench.passAnswers()
        }
        Log.i("E2E", "answers dropped: $dropped")
        assertTrue("the bench dropped no answer", dropped > 0)
        assertTrue(
            "the composer let go of the text",
            compose.onAllNodes(hasContentDescription("Message input") and hasText(prompt)).fetchSemanticsNodes().isNotEmpty(),
        )

        compose.onNodeWithText("Retry").performClick()
        waitForText("Reply to the one prompt")
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasContentDescription("Message input") and hasText(prompt)).fetchSemanticsNodes().isEmpty()
        }
        waitUntilNoDescription("Stop")
        Thread.sleep(1_000)
        assertEquals(1, compose.onAllNodesWithText(prompt, substring = true).fetchSemanticsNodes().size)
        assertFalse(isShown("Reply to a duplicate"))
        assertEquals(1, Bench.requests(marker).count { request -> request.userTexts.any { it.contains(prompt) } })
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

        // The chat moves into the fork, history and all.
        waitForText("Fork: Source $marker")
        waitForText("Before the fork")
        waitForDescription("Message input")
    }

    @Test
    fun aPromptQueuedElsewhereShowsQueuedThenRunsWhenTheTurnEnds() {
        val hold = "$marker-hold"
        Bench.script("$marker-first", hold(hold, after = 1, step = say("First ", "reply")))
        Bench.script("$marker-second", say("Second reply"))
        val id = Bench.createSession()
        Bench.sendPrompt(id, "$marker-first go")
        Bench.awaitHold(hold)
        Bench.sendPrompt(id, "$marker-second waits its turn")

        App.openSession(id)

        waitForText("$marker-second waits its turn")
        waitForText("Queued #1")
        Bench.releaseHold(hold)
        waitForText("Second reply")
        waitUntilGone("Queued #1")
        // Once both turns are over, and the queue read their start triggers is in.
        waitUntilNoDescription("Stop")
        Thread.sleep(1_000)
        assertEquals(1, compose.onAllNodesWithText("$marker-second waits its turn", substring = true).fetchSemanticsNodes().size)
    }

    @Test
    fun aQueuedPromptCanBeCancelledFromItsBubble() {
        val hold = "$marker-hold"
        Bench.script("$marker-first", hold(hold, after = 1, step = say("First ", "reply")))
        Bench.script("$marker-second", say("Second reply"))
        val id = Bench.createSession()
        Bench.sendPrompt(id, "$marker-first go")
        Bench.awaitHold(hold)
        Bench.sendPrompt(id, "$marker-second queued by mistake")

        App.openSession(id)
        waitForText("Queued #1")

        firstNodeWithText("$marker-second queued by mistake").performTouchInput { longClick() }
        compose.onNodeWithText("Cancel").performClick()

        waitUntilGone("$marker-second queued by mistake")
        assertFalse(isShown("Queued #"))
        Bench.releaseHold(hold)
        waitForText("First reply")
        waitUntilNoDescription("Stop")
        // Past the queue read the turn's end triggers: the prompt stays gone.
        Thread.sleep(1_000)
        assertFalse(isShown("$marker-second queued by mistake"))
        assertTrue("the cancelled prompt reached the model", Bench.requests("$marker-second").isEmpty())
    }

    @Test
    fun cancellingTheFirstQueuedPromptMovesTheNextUp() {
        val hold = "$marker-hold"
        Bench.script("$marker-first", hold(hold, after = 1, step = say("First ", "reply")))
        Bench.script("$marker-second", say("Second reply"))
        Bench.script("$marker-third", say("Third reply"))
        val id = Bench.createSession()
        Bench.sendPrompt(id, "$marker-first go")
        Bench.awaitHold(hold)
        Bench.sendPrompt(id, "$marker-second withdrawn")
        Bench.sendPrompt(id, "$marker-third kept")

        App.openSession(id)
        waitForText("Queued #2")

        firstNodeWithText("$marker-second withdrawn").performTouchInput { longClick() }
        compose.onNodeWithText("Cancel").performClick()

        waitUntilGone("$marker-second withdrawn")
        waitUntilGone("Queued #2")
        assertEquals(1, compose.onAllNodesWithText("Queued #1").fetchSemanticsNodes().size)
        assertTrue(isShown("$marker-third kept"))
        Bench.releaseHold(hold)
        waitForText("Third reply")
        assertTrue("the cancelled prompt reached the model", Bench.requests("$marker-second").isEmpty())
    }

    @Test
    fun aModelFailureShowsTheServersNoticeUntilDismissed() {
        // 400 is not retried: the turn fails at once and the server sends a notice.
        Bench.script(marker, httpError(400))
        openNewSession()

        send("$marker fail now")

        waitForDescription("Dismiss notice")
        waitForText("testkit error 400", substring = false)
        // The turn's end and the frames after it leave the banner up.
        waitForText("Stopped: error")
        waitUntilNoDescription("Stop")
        Thread.sleep(1_000)
        assertTrue("the notice went away by itself", isShown("testkit error 400", exact = true))
        compose.onNodeWithContentDescription("Dismiss notice").performClick()
        waitUntilNoDescription("Dismiss notice")
        assertFalse(isShown("testkit error 400", exact = true))
        waitForText("Stopped: error")
    }

    @Test
    fun aTurnThatEndsWhileTheAppIsAwayShowsItsReplyOnceOnReturn() {
        val hold = "$marker-hold"
        Bench.script(marker, hold(hold, after = 1, step = say("Begun ", "and finished while away")))
        // Titled: an untitled session takes its first prompt as the top bar's title.
        openNewSession("Away $marker")
        send("$marker work while I am away")
        Bench.awaitHold(hold)
        waitForText("Begun")

        App.goHome()
        Bench.releaseHold(hold)
        eventually { Bench.requestStates(marker).contains("finished") }
        // Past the few seconds the connection outlives its last screen: the return
        // opens a new one.
        Thread.sleep(6_000)
        App.bringBack()

        waitForText("Begun and finished while away")
        // The turn that ended while away no longer reads as running.
        waitUntilNoDescription("Stop")
        waitUntilGone("Thinking…")
        assertEquals(1, compose.onAllNodesWithText("Begun and finished while away", substring = true).fetchSemanticsNodes().size)
        assertEquals(1, compose.onAllNodesWithText("$marker work while I am away", substring = true).fetchSemanticsNodes().size)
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

    private companion object {
        const val NEVER_ASK = "auto"
    }
}

private const val STEER_WAITING = "Waiting for the current step to finish"
