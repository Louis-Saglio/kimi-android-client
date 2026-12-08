package fr.louissaglio.kimi.android.e2e

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.louissaglio.kimi.android.e2e.Model.say
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The session list: creating a session from it, opening an existing one. */
@RunWith(AndroidJUnit4::class)
class SessionsTest : E2eTest() {

    @Test
    fun aSessionCreatedFromTheListOpensItsChat() {
        Bench.script(marker, say("Ready in the new session"))
        val folder = "new-$marker"
        val dir = Bench.createDirectory(folder)

        compose.onNodeWithContentDescription("New session").performClick()
        compose.onAllNodes(hasSetTextAction() and hasAnyAncestor(isDialog())).onFirst()
            .performTextReplacement(dir)
        compose.onNodeWithText("Create").performClick()
        waitForDescription("Message input")

        send("$marker hello")
        waitForText("Ready in the new session")

        compose.onNodeWithContentDescription("Back").performClick()
        waitForInList(hasText("$folder · ", substring = true) and hasClickAction())
    }

    @Test
    fun aSessionStartedInANewWorktreeRunsThePromptSentDuringItsSetup() {
        Bench.script(marker, say("Ready in the worktree"), say("Reply to a second prompt"))
        val folder = "repo-$marker"
        val title = "Held $marker"
        val prompt = "$marker hello"
        val second = "$marker second"
        val repository = Bench.createDirectory(folder, git = true, holdCheckout = true)
        try {
            // The server knows a folder's workspace once a session was made in it.
            Bench.createSession(cwd = repository)

            compose.onNodeWithContentDescription("New session").performClick()
            val fields = compose.onAllNodes(hasSetTextAction() and hasAnyAncestor(isDialog()))
            fields[0].performTextReplacement(repository)
            fields[1].performTextReplacement(title)
            waitForText("Worktree", substring = false)
            compose.onNodeWithText("Worktree").performClick()
            waitForText("Source branch")
            waitForText("main", substring = false)
            compose.onNodeWithText("Create").performClick()
            waitForDescription("Message input")

            val answeredBefore = Bench.answeredCount()
            send(prompt)
            waitForText("Preparing the worktree")
            waitForText("Waiting for the worktree")
            // The queue read that follows the held prompt's answer does not list it.
            eventually { queueReadAfterSend(Bench.answeredSince(answeredBefore)) }

            // A second prompt is refused while the first is held; it never steers into
            // the project directory, and its text stays in the composer.
            compose.onNodeWithContentDescription("Message input").performTextReplacement(second)
            compose.onNode(hasContentDescription("Send") or hasText("Steer", substring = false)).performClick()
            waitForText("another prompt is already waiting")
            assertTrue(
                "the composer let go of the refused text",
                compose.onAllNodes(hasContentDescription("Message input") and hasText(second)).fetchSemanticsNodes().isNotEmpty(),
            )
            assertEquals(1, compose.onAllNodesWithText(prompt, substring = true).fetchSemanticsNodes().size)

            // A chat opened again during the setup shows the held prompt from the session.
            hideKeyboard()
            compose.onNodeWithContentDescription("Back").performClick()
            waitForInList(hasText(title) and hasClickAction())
            firstNodeWithText(title).performClick()
            waitForText("Waiting for the worktree")
            waitForText(prompt)
            assertEquals(1, compose.onAllNodesWithText(prompt, substring = true).fetchSemanticsNodes().size)

            Bench.createDirectory("$folder-go")
            waitForText("Ready in the worktree")
            waitForText("Worktree · kimi/")
            val requests = Bench.requests(marker)
            assertEquals(listOf("finished"), requests.map { it.state })
            assertTrue("the second prompt ran", requests.none { request -> request.userTexts.any { second in it } })
        } finally {
            Bench.createDirectory("$folder-go")
        }
    }

    @Test
    fun aWorktreeWhoseSetupFailedContinuesInTheProjectFolder() {
        Bench.script(marker, say("Ready in the project folder"))
        val folder = "repo-$marker"
        val prompt = "$marker hello"
        val repository = Bench.createDirectory(folder, git = true, holdCheckout = true, failCheckout = true)
        try {
            App.openSession(Bench.createSession(cwd = repository, worktreeBranch = "main"))
            waitForDescription("Message input")
            waitForText("Creating the worktree from main")
            send(prompt)
            waitForText("Waiting for the worktree")

            Bench.createDirectory("$folder-go")
            waitForText("The worktree could not be created")
            waitForText("Failed at: create the worktree from main")
            waitForText("bench: checkout refused")
            waitForText("Your message waits")
            assertEquals(1, compose.onAllNodesWithText(prompt, substring = true).fetchSemanticsNodes().size)
            assertTrue("the held prompt ran before the user chose", Bench.requests(marker).isEmpty())

            hideKeyboard()
            compose.onNode(hasText("Continue in the project folder") and hasClickAction()).performClick()
            waitForText("Ready in the project folder")
            waitUntilGone("The worktree could not be created")
            waitForText(repository, substring = false)
            assertEquals(1, compose.onAllNodesWithText(prompt, substring = true).fetchSemanticsNodes().size)
            assertEquals(listOf("finished"), Bench.requestStates(marker))
        } finally {
            Bench.createDirectory("$folder-go")
        }
    }

    @Test
    fun aWorktreeWhoseSetupFailedIsRetriedOnceTheCauseIsGone() {
        Bench.script(marker, say("Ready in the retried worktree"))
        val folder = "repo-$marker"
        val prompt = "$marker hello"
        val repository = Bench.createDirectory(folder, git = true, failCheckout = true)
        App.openSession(Bench.createSession(cwd = repository, worktreeBranch = "main"))
        waitForDescription("Message input")
        waitForText("The worktree could not be created")
        // A failed setup still holds the next prompt.
        send(prompt)
        waitForText(prompt)
        waitForText("Your message waits")

        Bench.createDirectory("$folder-fixed")
        hideKeyboard()
        compose.onNode(hasText("Retry", substring = false) and hasClickAction()).performClick()
        waitForText("Ready in the retried worktree")
        waitForText("Worktree · kimi/")
        assertFalse(isShown("The worktree could not be created"))
        assertEquals(listOf("finished"), Bench.requestStates(marker))
    }

    @Test
    fun aRunningWorktreeSetupIsStoppedThenRetried() {
        val folder = "repo-$marker"
        val repository = Bench.createDirectory(folder, git = true, holdCheckout = true)
        try {
            App.openSession(Bench.createSession(cwd = repository, worktreeBranch = "main"))
            waitForDescription("Message input")
            waitForText("Creating the worktree from main")
            compose.onNode(hasText("Stop setup") and hasClickAction()).performClick()
            waitForText("The worktree setup was stopped")
            waitForText("Stopped at: create the worktree from main")

            Bench.createDirectory("$folder-go")
            compose.onNode(hasText("Retry", substring = false) and hasClickAction()).performClick()
            waitForText("Worktree · kimi/")
            assertFalse(isShown("The worktree setup was stopped"))
        } finally {
            Bench.createDirectory("$folder-go")
        }
    }

    /** A queue read (`GET …/prompts`) answered after the prompt's own answer. */
    private fun queueReadAfterSend(answered: List<String>): Boolean {
        val sent = answered.indexOfFirst { it.startsWith("POST ") && it.endsWith("/prompts") }
        return sent >= 0 && answered.drop(sent + 1).any { it.startsWith("GET ") && it.endsWith("/prompts") }
    }

    @Test
    fun aFolderThatIsNoRepositoryOffersNoWorktree() {
        Bench.script(marker, say("Ready in the plain folder"))
        val repository = Bench.createDirectory("repo-$marker", git = true)
        val folder = Bench.createDirectory("plain-$marker")
        Bench.createSession(cwd = repository)
        Bench.createSession(cwd = folder)

        compose.onNodeWithContentDescription("New session").performClick()
        val directoryField = compose.onAllNodes(hasSetTextAction() and hasAnyAncestor(isDialog())).onFirst()
        directoryField.performTextReplacement(repository)
        waitForText("Worktree", substring = false)
        directoryField.performTextReplacement(folder)
        waitForText("is not a Git repository")
        assertFalse(isShown("Environment"))
        compose.onNodeWithText("Create").performClick()
        waitForDescription("Message input")

        send("$marker hello")
        waitForText("Ready in the plain folder")
        waitForText(folder, substring = false)
        assertEquals(listOf("finished"), Bench.requestStates(marker))
    }

    @Test
    fun anExistingSessionOpensWithItsHistory() {
        Bench.script(marker, say("An answer from before"))
        val title = "History $marker"
        Bench.createSession(title = title, prompts = listOf("$marker earlier question"))

        // The list shows its cached rows and never refreshes itself (another client
        // created this session): pull to refresh, as a user would.
        App.openSessionList()
        compose.onAllNodes(hasScrollAction()).onFirst().performTouchInput { swipeDown() }
        waitForInList(hasText(title))
        firstNodeWithText(title).performClick()

        waitForText("$marker earlier question")
        waitForText("An answer from before")
    }
}
