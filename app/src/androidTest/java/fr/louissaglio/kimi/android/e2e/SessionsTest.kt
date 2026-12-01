package fr.louissaglio.kimi.android.e2e

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.louissaglio.kimi.android.e2e.Model.say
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
