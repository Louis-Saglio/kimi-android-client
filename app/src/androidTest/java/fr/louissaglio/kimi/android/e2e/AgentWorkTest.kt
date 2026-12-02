package fr.louissaglio.kimi.android.e2e

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.louissaglio.kimi.android.e2e.Model.call
import fr.louissaglio.kimi.android.e2e.Model.hold
import fr.louissaglio.kimi.android.e2e.Model.reply
import fr.louissaglio.kimi.android.e2e.Model.say
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The agent's work around the conversation: its todo list, background jobs, sub-agents. */
@RunWith(AndroidJUnit4::class)
class AgentWorkTest : E2eTest() {

    @Test
    fun theTodoWidgetFollowsTheAgentsList() {
        val hold = "$marker-hold"
        Bench.script(
            marker,
            todos("done" to "Plan $marker", "in_progress" to "Build", "pending" to "Ship"),
            hold(hold, after = 0, step = todos("done" to "Plan $marker", "done" to "Build", "done" to "Ship")),
            say("All done"),
        )
        openNewSession(permissionMode = NEVER_ASK)

        send("$marker work through a list")
        Bench.awaitHold(hold)
        waitForText("Todos · 1/3")
        compose.onAllNodes(hasContentDescription("Todos,", substring = true)).onFirst().performClick()
        waitForText("Plan $marker")

        Bench.releaseHold(hold)
        waitForText("All done")
        waitForText("Todos · 3/3")
    }

    @Test
    fun aBackgroundCommandShowsInTheJobsAndFinishes() {
        val go = "go-$marker"
        Bench.script(
            marker,
            call(
                "Bash",
                "command" to "echo started; while [ ! -d ../$go ]; do sleep 0.1; done; echo finished",
                "description" to "Background $marker",
                "run_in_background" to true,
            ),
            say("Started it in the background"),
            say("The background job reported back"), // the turn the job's end opens
        )
        openNewSession(permissionMode = NEVER_ASK)

        send("$marker start a job")
        waitForText("Started it in the background")
        waitForText("Jobs · 0/1") // finished of total

        compose.onAllNodes(hasContentDescription("Jobs,", substring = true)).onFirst().performClick()
        waitForText("Background $marker")
        compose.onAllNodes(hasText("Background $marker", substring = true) and hasClickAction()).onFirst().performClick()
        waitForDescription("Job running")
        waitForText("started") // the output so far

        Bench.createDirectory(go)
        waitForText("finished")
        waitForText("completed")
    }

    @Test
    fun aRunningJobCanBeStopped() {
        Bench.script(
            marker,
            call(
                "Bash",
                "command" to "while true; do sleep 0.1; done",
                "description" to "Endless $marker",
                "run_in_background" to true,
            ),
            say("Running forever"),
            say("Noted, it was stopped"),
        )
        openNewSession(permissionMode = NEVER_ASK)
        send("$marker start an endless job")
        waitForText("Running forever")
        waitForText("Jobs · 0/1") // finished of total

        compose.onAllNodes(hasContentDescription("Jobs,", substring = true)).onFirst().performClick()
        waitForText("Jobs · 1 running")
        assertFalse("one running job offered Stop all", isShown("Stop all"))
        compose.onNodeWithContentDescription("Stop Endless $marker").performClick()

        waitForText("cancelled", substring = true)
    }

    @Test
    fun stopAllStopsEveryRunningJob() {
        Bench.script(
            marker,
            twoBackgroundCommands("while true; do sleep 0.1; done"),
            say("Both are running"),
            say("Noted, one was stopped"), // the turns the stopped jobs open
            say("Noted, both were stopped"),
        )
        openNewSession(permissionMode = NEVER_ASK)
        send("$marker start two endless jobs")
        waitForText("Both are running")
        waitForText("Jobs · 0/2")

        openJobsAndStopAll()
        confirmStopAll()

        waitForBothJobs("cancelled")
        waitForText("Jobs · 0 running")
        pressBack()
        waitForText("Jobs · 2/2")
    }

    @Test
    fun stopAllLeavesTheRunningTurnGoing() {
        val hold = "$marker-hold"
        Bench.script(
            marker,
            twoBackgroundCommands("while true; do sleep 0.1; done"),
            hold(hold, after = 1, step = say("Still ", "going")),
            say("Noted, one was stopped"), // the turns the stopped jobs open
            say("Noted, both were stopped"),
        )
        openNewSession(permissionMode = NEVER_ASK)
        send("$marker start two endless jobs and keep going")
        Bench.awaitHold(hold)
        waitForText("Jobs · 0/2")

        openJobsAndStopAll()
        confirmStopAll()

        waitForBothJobs("cancelled")
        waitForText("Jobs · 0 running")
        pressBack()
        waitForText("Jobs · 2/2")
        waitForDescription("Stop") // the composer's: the turn still runs
        assertFalse("the turn's model request was aborted", Bench.requestStates(marker).contains("aborted"))

        Bench.releaseHold(hold)
        waitForText("Still going")
    }

    @Test
    fun cancellingStopAllLeavesTheJobsRunning() {
        val go = "go-$marker"
        Bench.script(
            marker,
            twoBackgroundCommands("while [ ! -d ../$go ]; do sleep 0.1; done"),
            say("Both are running"),
            say("One finished"), // the turns the jobs' ends open
            say("Both finished"),
        )
        openNewSession(permissionMode = NEVER_ASK)
        send("$marker start two gated jobs")
        waitForText("Both are running")
        waitForText("Jobs · 0/2")

        try {
            openJobsAndStopAll()
            compose.onAllNodes(hasText("Cancel") and hasClickAction()).onFirst().performClick()
            waitUntilGone("Stop 2 running jobs?")

            Thread.sleep(1_000) // a stop sent anyway would have flipped a row by now
            waitForBothJobs("running")
            waitForText("Jobs · 2 running")
        } finally {
            Bench.createDirectory(go)
        }
    }

    /** Two background commands running [command], started in one model reply. */
    private fun twoBackgroundCommands(command: String): JSONObject =
        reply(
            call("Bash", "command" to command, "description" to "First $marker", "run_in_background" to true),
            call("Bash", "command" to command, "description" to "Second $marker", "run_in_background" to true),
        )

    /** Opens the jobs sheet with both jobs running and taps Stop all; ends on its confirmation. */
    private fun openJobsAndStopAll() {
        compose.onAllNodes(hasContentDescription("Jobs,", substring = true)).onFirst().performClick()
        waitForText("Jobs · 2 running")
        compose.onAllNodes(hasText("Stop all") and hasClickAction()).onFirst().performClick()
        waitForText("Stop 2 running jobs?")
    }

    private fun confirmStopAll() {
        compose.onAllNodes(hasText("Stop") and hasClickAction()).onFirst().performClick()
        waitUntilGone("Stop 2 running jobs?")
    }

    private fun waitForBothJobs(status: String) {
        waitForDescription("First $marker, bash, $status", substring = true)
        waitForDescription("Second $marker, bash, $status", substring = true)
    }

    @Test
    fun aSubAgentOpensItsLivePage() {
        val sub = "$marker-sub"
        val hold = "$marker-hold"
        Bench.script(
            marker,
            call("Agent", "description" to "Helper $marker", "prompt" to "$sub look around"),
            say("The helper is done"),
        )
        Bench.script(sub, hold(hold, after = 1, step = say("Helper ", "reporting")))
        openNewSession(permissionMode = NEVER_ASK)

        send("$marker delegate")
        Bench.awaitHold(hold)
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasContentDescription("Open sub-agent")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodes(hasContentDescription("Open sub-agent")).onFirst().performClick()

        waitForText("$sub look around")
        waitForText("Helper")
        Bench.releaseHold(hold)
        waitForText("Helper reporting")

        // Back within the few seconds a left sub-agent stays subscribed: the page shows
        // what it showed, never its loading state.
        App.goHome()
        Thread.sleep(1_000)
        App.bringBack()
        val watchUntil = System.currentTimeMillis() + 1_500
        while (System.currentTimeMillis() < watchUntil) {
            assertTrue("the page lost its content on return", isShown("Helper reporting"))
            Thread.sleep(50)
        }

        compose.onNodeWithContentDescription("Back").performClick()
        waitForText("The helper is done")
        // Past those few seconds the sub-agent is unsubscribed: opening it again
        // subscribes it anew, and its conversation arrives again.
        Thread.sleep(6_000)
        compose.onAllNodes(hasContentDescription("Open sub-agent")).onFirst().performScrollTo().performClick()
        waitForText("Helper reporting")
        waitForText("Completed")
    }

    @Test
    fun aForegroundSubAgentCanBeSentToTheBackground() {
        val sub = "$marker-sub"
        val hold = "$marker-hold"
        Bench.script(
            marker,
            call("Agent", "description" to "Slow helper $marker", "prompt" to "$sub take your time"),
            say("Carrying on while it works"),
            say("The helper reported back"), // the turn the background agent's end opens
        )
        Bench.script(sub, hold(hold, after = 1, step = say("Still ", "working")))
        openNewSession(permissionMode = NEVER_ASK)
        send("$marker delegate slowly")
        Bench.awaitHold(hold)
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasContentDescription("Open sub-agent")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodes(hasContentDescription("Open sub-agent")).onFirst().performClick()
        waitForText("$sub take your time")

        compose.onNodeWithContentDescription("Sub-agent options").performClick()
        // Enabled once the sub-agent's task id has arrived.
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasText("To background") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodes(hasText("To background") and hasClickAction()).onFirst().performClick()
        waitForText("Moved to background")
        compose.onNodeWithContentDescription("Back").performClick()

        waitForText("Carrying on while it works")
        Bench.releaseHold(hold)
    }

    @Test
    fun aFinishedSubAgentOffersToContinueIt() {
        val sub = "$marker-sub"
        Bench.script(
            marker,
            call("Agent", "description" to "Helper $marker", "prompt" to "$sub look around", "run_in_background" to true),
            say("Started the helper"),
            say("The helper is done"),
        )
        Bench.script(sub, say("Found it"))
        openNewSession(permissionMode = NEVER_ASK)

        send("$marker delegate in the background")
        waitForText("The helper is done")

        // The sub-agent's page carries the resume hint's Continue. The spawn row has
        // scrolled above the list's top by now.
        compose.onAllNodes(hasContentDescription("Open sub-agent")).onFirst().performScrollTo().performClick()
        waitForText("Found it")
        waitForText("Continue")
        compose.onAllNodes(hasText("Continue") and hasClickAction()).onFirst().performClick()

        // The composer holds the suggested resume call, ready to send or edit.
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasContentDescription("Message input") and hasText("Agent(resume=", substring = true))
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun aTurnLeavingABackgroundSubAgentFreesTheComposerUntilItsCompletionTurn() {
        val sub = "$marker-sub"
        val hold = "$marker-hold"
        Bench.script(
            marker,
            call("Agent", "description" to "Helper $marker", "prompt" to "$sub look around", "run_in_background" to true),
            say("Started the helper"),
            say("The helper reported back"), // the turn the agent's completion opens
        )
        Bench.script(sub, hold(hold, after = 1, step = say("Still ", "looking")))
        openNewSession(permissionMode = NEVER_ASK)

        send("$marker delegate in the background")
        Bench.awaitHold(hold)
        waitForText("Started the helper")
        waitUntilNoDescription("Stop")
        waitForDescription("Send")
        waitForText("Jobs · 0/1") // finished of total
        compose.onAllNodes(hasContentDescription("Jobs,", substring = true)).onFirst().performClick()
        waitForText("Jobs · 1 running")
        waitForText("Helper $marker")
        pressBack()
        waitUntilGone("Jobs · 1 running")
        assertTrue("the composer went back to work while the agent ran", isDescriptionShown("Send"))

        Bench.releaseHold(hold)
        waitForText("The helper reported back")
        waitForText("Jobs · 1/1")
    }

    @Test
    fun aSubAgentsApprovalNamesTheAskingSubAgent() {
        val sub = "$marker-sub"
        Bench.script(
            marker,
            call("Agent", "description" to "Asker $marker", "prompt" to "$sub run something"),
            say("The asker finished"),
        )
        Bench.script(sub, call("Bash", "command" to "echo from-the-sub-\$((40 + 2))", "description" to "Sub command $marker"), say("Ran it"))
        openNewSession() // Always Ask: the sub-agent's command needs approval

        send("$marker delegate a command")

        waitForText("Sub-agent · Asker $marker") // its spawn description names it
        waitForText("Permission request")
        compose.onAllNodes(hasText("Allow") and hasClickAction()).onFirst().performClick()
        waitForText("The asker finished")
    }

    @Test
    fun aSwarmShowsItsMembersAndTheirProgress() {
        openSwarmWithAHeldMember()

        waitForText("Swarm $marker #2")
        waitForText("Working") // the held member
        waitForText("Completed") // the other one
        waitForText("Still") // the held member's streamed reply so far
        Bench.releaseHold(heldMember)
        compose.onNodeWithContentDescription("Back").performClick()
        waitForText("The swarm is done")
    }

    @Test
    fun aSwarmMemberCanBeStopped() {
        openSwarmWithAHeldMember()
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasContentDescription("Stop") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodes(hasContentDescription("Stop") and isEnabled()).onFirst().performClick()

        eventually { Bench.requestStates("$marker-m").contains("aborted") }
        compose.onNodeWithContentDescription("Back").performClick()
        waitForText("The swarm is done")
    }

    private val heldMember get() = "$marker-hold"

    /** A two-member swarm whose first member to ask is held mid-reply; ends on its roster. */
    private fun openSwarmWithAHeldMember() {
        val member = "$marker-m"
        Bench.script(
            marker,
            call(
                "AgentSwarm",
                "description" to "Swarm $marker",
                "prompt_template" to "$member check {{item}}",
                "items" to JSONArray(listOf("alpha", "beta")),
            ),
            say("The swarm is done"),
        )
        // Both members share the lane: the first to ask is held, the second answers.
        Bench.script(member, hold(heldMember, after = 1, step = say("Still ", "checking")), say("Checked"))
        openNewSession(permissionMode = NEVER_ASK)

        compose.onNodeWithContentDescription("Swarm mode").performClick() // only the user can turn it on
        send("$marker fan out")
        Bench.awaitHold(heldMember)

        waitForText("2 members")
        compose.onAllNodes(hasContentDescription("Open swarm", substring = true) and hasClickAction())
            .onFirst().performClick()
        waitForText("Swarm $marker #1")
    }

    @Test
    fun goalToolsShowLeanRows() {
        Bench.script(
            marker,
            call("CreateGoal", "objective" to "Ship the $marker release"),
            call("UpdateGoal", "status" to "complete"),
            say("Goal reached"),
        )
        openNewSession(permissionMode = NEVER_ASK)

        send("$marker set a goal")

        waitForText("Goal reached")
        waitForText("Ship the $marker release")
    }

    private fun todos(vararg items: Pair<String, String>): JSONObject =
        call(
            "TodoList",
            "todos" to JSONArray(items.map { (status, title) -> JSONObject().put("title", title).put("status", status) }),
        )

    private companion object {
        const val NEVER_ASK = "auto"
    }
}
