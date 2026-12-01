package fr.louissaglio.kimi.android.e2e

import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.louissaglio.kimi.android.e2e.Model.bash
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

    /** The server asks for parallel calls one after the other, never side by side. */
    @Test
    fun parallelToolCallsAskOneAfterTheOther() {
        Bench.script(
            marker,
            reply(bash("echo $marker-first"), bash("echo $marker-second")),
            say("Both commands ran"),
        )
        openNewSession()

        send("$marker run two commands")

        // A command waiting for approval shows twice: its row and the card.
        compose.waitUntil(TIMEOUT_MS) { countText("echo $marker-first") == 2 }
        compose.onNodeWithText("Allow").performClick()
        compose.waitUntil(TIMEOUT_MS) { countText("echo $marker-second") == 2 }
        compose.onNodeWithText("Allow").performClick()
        waitForText("Both commands ran")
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
