package fr.louissaglio.kimi.android.e2e

import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.louissaglio.kimi.android.e2e.Model.call
import fr.louissaglio.kimi.android.e2e.Model.say
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Questions the agent asks (AskUserQuestion) and what the answer tells the model. */
@RunWith(AndroidJUnit4::class)
class QuestionTest : E2eTest() {

    @Test
    fun theChosenOptionReachesTheModel() {
        Bench.script(marker, ask("Which colour?", "Red", "Blue"), say("Blue it is"))
        openNewSession()

        send("$marker ask me")
        waitForText("Which colour?")
        compose.onNodeWithText("Blue").performClick()
        compose.onNodeWithText("Submit").performClick()

        waitForText("Blue it is")
        assertAnswerContains("Blue")
    }

    @Test
    fun severalOptionsCanBeChosenInAMultiSelectQuestion() {
        Bench.script(marker, ask("Which toppings?", "Cheese", "Olives", "Basil", multiSelect = true), say("Noted"))
        openNewSession()

        send("$marker ask me")
        waitForText("Which toppings?")
        compose.onNodeWithText("Cheese").performClick()
        compose.onNodeWithText("Basil").performClick()
        compose.onNodeWithText("Submit").performClick()

        waitForText("Noted")
        assertAnswerContains("Cheese")
        assertAnswerContains("Basil")
    }

    @Test
    fun aFreeTextAnswerReachesTheModel() {
        Bench.script(marker, ask("Which colour?", "Red", "Blue"), say("Green then"))
        openNewSession()

        send("$marker ask me")
        waitForText("Which colour?")
        compose.onAllNodes(hasSetTextAction()).filterToOne(hasText("Other answer…"))
            .performTextReplacement("Green, $marker")
        hideKeyboard()
        compose.onNodeWithText("Submit").performClick()

        waitForText("Green then")
        assertAnswerContains("Green, $marker")
    }

    @Test
    fun aDismissedQuestionTellsTheModel() {
        Bench.script(marker, ask("Which colour?", "Red", "Blue"), say("Fine, no colour"))
        openNewSession()

        send("$marker ask me")
        waitForText("Which colour?")
        compose.onNodeWithText("Dismiss").performClick()

        waitForText("Fine, no colour")
        val result = Bench.requests(marker)[1].toolResult.orEmpty()
        assertTrue("dismissal not reported: $result", result.contains("dismiss", ignoreCase = true))
    }

    @Test
    fun aMinimizedQuestionComesBackFromItsRow() {
        Bench.script(marker, ask("Which colour?", "Red", "Blue"), say("Red it is"))
        openNewSession()

        send("$marker ask me")
        waitForText("Which colour?")
        compose.onNodeWithContentDescription("Minimize question").performClick()
        waitUntilGone("Question from Kimi")

        firstNodeWithText("Which colour?").performClick()
        waitForText("Question from Kimi")
        compose.onNodeWithText("Red").performClick()
        compose.onNodeWithText("Submit").performClick()
        waitForText("Red it is")
    }

    @Test
    fun anAnsweredQuestionReadsBackAsAnswered() {
        Bench.script(marker, ask("Which colour?", "Red", "Blue"), say("Red it is"))
        openNewSession()
        send("$marker ask me")
        waitForText("Which colour?")
        compose.onNodeWithText("Red").performClick()
        compose.onNodeWithText("Submit").performClick()
        waitForText("Red it is")

        firstNodeWithText("Which colour?").performClick()

        waitForText("Question from Kimi · answered")
        compose.onNodeWithContentDescription("Close").performClick()
        waitUntilGone("Question from Kimi")
    }

    private fun assertAnswerContains(text: String) {
        val result = Bench.requests(marker)[1].toolResult.orEmpty()
        assertTrue("\"$text\" not in the answer the model got: $result", result.contains(text))
    }

    private fun ask(question: String, vararg options: String, multiSelect: Boolean = false): JSONObject =
        call(
            "AskUserQuestion",
            "questions" to JSONArray().put(
                JSONObject()
                    .put("question", question)
                    .put("header", "Choice")
                    .put("multi_select", multiSelect)
                    .put("options", JSONArray(options.map { JSONObject().put("label", it).put("description", "") })),
            ),
        )
}
