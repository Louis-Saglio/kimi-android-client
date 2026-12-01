package fr.louissaglio.kimi.android.e2e

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.louissaglio.kimi.android.e2e.Model.call
import fr.louissaglio.kimi.android.e2e.Model.hold
import fr.louissaglio.kimi.android.e2e.Model.say
import org.json.JSONArray
import org.json.JSONObject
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
        compose.onNodeWithContentDescription("Stop Endless $marker").performClick()

        waitForText("cancelled", substring = true)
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
        compose.onNodeWithContentDescription("Back").performClick()
        waitForText("The helper is done")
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
