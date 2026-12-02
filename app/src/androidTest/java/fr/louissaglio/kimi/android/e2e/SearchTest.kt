package fr.louissaglio.kimi.android.e2e

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.louissaglio.kimi.android.e2e.Model.say
import org.junit.Test
import org.junit.runner.RunWith

/** Message search, across sessions and inside one. The bench enables the server's index. */
@RunWith(AndroidJUnit4::class)
class SearchTest : E2eTest() {

    private val word = "zebra" + marker.takeLast(8)

    @Test
    fun aSearchAcrossSessionsOpensTheMatchingSession() {
        Bench.script(marker, say("Nothing about it"))
        Bench.createSession(title = "Search $marker", prompts = listOf("$marker remember the $word"))

        compose.onNodeWithContentDescription("Search messages").performClick()
        // The index catches up in the background ("Search index rebuilding" shows
        // meanwhile): search again until the new session is in, as a user would.
        eventually {
            search(word)
            compose.waitForIdle()
            isShown("Search $marker")
        }
        compose.onAllNodes(hasText("Search $marker", substring = true) and hasClickAction()).onFirst().performClick()
        waitForText("Nothing about it")
    }

    @Test
    fun aSearchInsideTheSessionFindsItsMessage() {
        Bench.script(marker, say("The $word is noted"))
        openNewSession(null, "$marker remember the $word")
        waitForText("The $word is noted")

        compose.onNodeWithContentDescription("Search in session").performClick()
        // The search field holds the word too: only a result row may match.
        val hit = hasText(word, substring = true) and hasClickAction() and !hasSetTextAction()
        // The server's index lags a new session: search again until it has the message.
        eventually {
            search(word)
            compose.waitForIdle()
            compose.onAllNodes(hit).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodes(hit).onFirst().performClick()
        waitForDescription("Message input")
    }

    private fun search(query: String) {
        val field = compose.onAllNodes(hasSetTextAction()).onFirst()
        field.performTextReplacement(query)
        field.performImeAction()
    }
}
