package fr.louissaglio.kimi.android.e2e

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.louissaglio.kimi.android.e2e.Model.call
import fr.louissaglio.kimi.android.e2e.Model.reply
import fr.louissaglio.kimi.android.e2e.Model.say
import org.junit.Test
import org.junit.runner.RunWith

/**
 * How tool calls show in the chat and the screens they open. The sessions run in
 * "Never Ask" so the tools run without an approval step (ApprovalTest covers that).
 */
@RunWith(AndroidJUnit4::class)
class ToolTest : E2eTest() {

    @Test
    fun aBashRowShowsItsDescriptionThenItsOutput() {
        Bench.script(
            marker,
            call("Bash", "command" to "echo out-\$((6 * 7))", "description" to "Compute $marker"),
            say("Computed"),
        )
        openNewSession(permissionMode = NEVER_ASK)

        send("$marker compute")

        waitForText("Computed")
        waitForText("Compute $marker")
        compose.onAllNodes(hasContentDescription("Expand tool details")).onFirst().performClick()
        waitForText("out-42")
    }

    @Test
    fun aRunningBashRowStreamsItsOutput() {
        val go = "go-$marker"
        Bench.script(
            marker,
            call(
                "Bash",
                "command" to "echo first-\$((40 + 2)); while [ ! -d ../$go ]; do sleep 0.1; done; echo second-\$((50 + 5))",
                "description" to "Stream $marker",
            ),
            say("Both printed"),
        )
        openNewSession(permissionMode = NEVER_ASK)

        send("$marker stream")

        waitForText("first-42")
        check(!isShown("second-55")) { "the second line showed before the command printed it" }
        Bench.createDirectory(go)
        waitForText("Both printed")
        waitUntilGone("first-42") // the finished row drops its live tail
        compose.onAllNodes(hasContentDescription("Expand tool details")).onFirst().performClick()
        waitForText("first-42")
        waitForText("second-55")
    }

    @Test
    fun consecutiveToolCallsGroupIntoOneCard() {
        Bench.script(
            marker,
            reply(
                call("Bash", "command" to "echo a", "description" to "First $marker"),
                call("Bash", "command" to "echo b", "description" to "Second $marker"),
                call("Bash", "command" to "echo c", "description" to "Third $marker"),
            ),
            say("Three done"),
        )
        openNewSession(permissionMode = NEVER_ASK)

        send("$marker three commands")

        waitForText("Three done")
        waitForText("3 tool calls · done")
    }

    @Test
    fun anEditOpensItsDiff() {
        val file = "${Bench.info.workspace}/edit-$marker.txt"
        Bench.script(
            marker,
            call("Write", "path" to file, "content" to "alpha\nbeta\ngamma\n"),
            call("Edit", "path" to file, "old_string" to "beta", "new_string" to "BETA $marker"),
            say("Edited"),
        )
        openNewSession(permissionMode = NEVER_ASK)

        send("$marker write then edit")
        waitForText("Edited")

        compose.onAllNodes(hasContentDescription("Open diff")).onFirst().performClick()

        waitForText("BETA $marker")
        waitForText("−1")
        waitForText("+1")
        compose.onNodeWithContentDescription("Back").performClick()
        waitForText("Edited")
    }

    @Test
    fun aWriteOpensTheFileContent() {
        val file = "${Bench.info.workspace}/write-$marker.txt"
        Bench.script(marker, call("Write", "path" to file, "content" to "line one\nline two $marker\n"), say("Written"))
        openNewSession(permissionMode = NEVER_ASK)

        send("$marker write a file")
        waitForText("Written")

        compose.onAllNodes(hasContentDescription("Open file")).onFirst().performClick()

        waitForText("line two $marker")
        compose.onNodeWithContentDescription("Back").performClick()
    }

    @Test
    fun aReadOpensWhatWasRead() {
        val file = "${Bench.info.workspace}/read-$marker.txt"
        Bench.script(
            marker,
            call("Write", "path" to file, "content" to "the content of $marker\n"),
            call("Read", "path" to file),
            say("Read it"),
        )
        openNewSession(permissionMode = NEVER_ASK)

        send("$marker read a file")
        waitForText("Read it")

        compose.onAllNodes(hasContentDescription("Open file")).fetchSemanticsNodes().size.let { count ->
            compose.onAllNodes(hasContentDescription("Open file"))[count - 1].performClick()
        }
        waitForText("the content of $marker")
    }

    @Test
    fun globAndGrepShowWhatTheyFound() {
        val dir = Bench.createDirectory("lookup-$marker")
        Bench.script(
            marker,
            call("Write", "path" to "$dir/found-$marker.md", "content" to "needle $marker here\n"),
            reply(
                call("Glob", "pattern" to "*.md", "path" to dir),
                call("Grep", "pattern" to "needle", "path" to dir, "output_mode" to "content", "-n" to true),
            ),
            say("Looked up"),
        )
        openNewSession(permissionMode = NEVER_ASK)

        send("$marker look things up")
        waitForText("Looked up")

        compose.onAllNodes(hasContentDescription("Expand tool details")).fetchSemanticsNodes().indices.forEach {
            compose.onAllNodes(hasContentDescription("Expand tool details")).onFirst().performClick()
        }
        waitForText("found-$marker.md")
        waitForText("needle $marker here")
    }

    @Test
    fun aTurnsFileChangesListOpensBeforeAndAfter() {
        val file = "${Bench.info.workspace}/changes-$marker.txt"
        Bench.script(
            marker,
            call("Write", "path" to file, "content" to "old line\n"),
            call("Edit", "path" to file, "old_string" to "old line", "new_string" to "new line $marker"),
            say("Changed"),
        )
        openNewSession(permissionMode = NEVER_ASK)
        send("$marker change a file")
        waitForText("Changed")

        compose.onNodeWithContentDescription("Session options").performClick()
        compose.onNodeWithText("Files changed").performClick()

        waitForText("changes-$marker.txt")
        compose.onAllNodes(hasText("changes-$marker.txt", substring = true)).onFirst().performClick()
        waitForText("new line $marker")
        compose.onNodeWithText("Before").performClick()
        waitUntilGone("new line $marker")
    }

    @Test
    fun aTurnAfterACompactionListsItsFileChanges() {
        val file = "${Bench.info.workspace}/compacted-$marker.txt"
        Bench.script(
            marker,
            say("History to compact"),
            say("Summary of $marker"),
            call("Write", "path" to file, "content" to "written after the compaction $marker\n"),
            say("Written"),
        )
        val id = Bench.createSession(prompts = listOf("$marker build some history"), permissionMode = NEVER_ASK)
        Bench.compact(id)
        App.openSession(id)
        waitForDescription("Open compaction summary")

        send("$marker write a file")
        waitForText("Written")
        compose.onNodeWithContentDescription("Session options").performClick()
        compose.onNodeWithText("Files changed").performClick()

        // The compaction holds ordinal 1 without a turn number: this turn is ordinal 2, turn 1.
        waitForText("Turn 1", substring = false)
        waitForText("compacted-$marker.txt")
        compose.onAllNodes(hasText("compacted-$marker.txt", substring = true)).onFirst().performClick()
        waitForText("written after the compaction $marker")
    }

    private companion object {
        const val NEVER_ASK = "auto"
    }
}
