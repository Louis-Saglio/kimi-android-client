package fr.louissaglio.kimi.android.e2e

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.louissaglio.kimi.android.e2e.Model.bash
import fr.louissaglio.kimi.android.e2e.Model.hold
import fr.louissaglio.kimi.android.e2e.Model.say
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/** The session list: what a row says, live status from other clients, and the row actions. */
@RunWith(AndroidJUnit4::class)
class SessionListTest : E2eTest() {

    private val title = "List $marker"

    @Test
    fun aRowShowsItsTitleWorkspaceAndDate() {
        val dir = Bench.createDirectory("proj-$marker")
        Bench.createSession(title = title, cwd = dir)

        refreshList()

        waitForRow(title, hasText("proj-$marker · ", substring = true))
    }

    @Test
    fun anUntitledSessionIsNamedAfterItsWorkspaceFolder() {
        val folder = "untitled-$marker"
        val id = Bench.createSession(cwd = Bench.createDirectory(folder))

        refreshList()
        waitForRowInList(folder)

        App.openSession(id)
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodesWithText(folder, substring = false).fetchSemanticsNodes().isNotEmpty()
        }
        assertFalse(isShown(id))
    }

    @Test
    fun longPressingARowRevealsItsFullName() {
        val long = "A rather long session name that the row has to cut short $marker the end"
        Bench.createSession(title = long)
        refreshList()
        waitForInList(hasText(long.take(20), substring = true))

        firstNodeWithText(long.take(20)).performTouchInput { longClick() }

        waitForText("$marker the end")
        compose.onNodeWithText("Close").performClick()
    }

    @Test
    fun aTurnRunningElsewhereShowsASpinnerThenAnUnreadDot() {
        val hold = "$marker-hold"
        Bench.script(marker, hold(hold, after = 1, step = say("Busy", " then done")))
        val id = Bench.createSession(title = title)
        refreshList()
        waitForRowInList(title)

        Bench.sendPrompt(id, "$marker work elsewhere")
        Bench.awaitHold(hold)
        waitForRow(title, hasContentDescription("Session running"))
        Bench.releaseHold(hold)

        waitForRow(title, hasContentDescription("Session has unread activity"))
    }

    @Test
    fun aTurnReadInTheChatLeavesNoUnreadDot() {
        // The list reads unread marks for the server it was opened with: reopen it now
        // that the app is connected to the bench.
        App.openSessionList()
        val hold = "$marker-hold"
        Bench.script(marker, hold(hold, after = 1, step = say("Busy", " then read")))
        val id = Bench.createSession(title = title)
        refreshList()
        waitForRowInList(title)
        Bench.sendPrompt(id, "$marker work elsewhere")
        Bench.awaitHold(hold)
        waitForRow(title, hasContentDescription("Session running"))

        compose.onAllNodes(row(title)).onFirst().performClick()
        waitForDescription("Message input")
        Bench.releaseHold(hold)
        waitForText("then read")
        compose.onNodeWithContentDescription("Back").performClick()
        awaitLiveList()
        val renamed = "Renamed $marker"
        Bench.renameSession(id, renamed)
        waitForRowInList(renamed)

        // The dot would come from an asynchronous store write: give it time to show.
        Thread.sleep(1_000)
        compose.waitForIdle()
        val unread = hasContentDescription("Session has unread activity")
        assertFalse(compose.onAllNodes(row(renamed) and (unread or hasAnyDescendant(unread))).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun aSessionWaitingForAnApprovalNeedsAttention() {
        Bench.script(marker, bash("echo $marker-\$((40 + 2))"), say("Done"))
        val id = Bench.createSession(title = title)
        refreshList()
        waitForRowInList(title)

        Bench.sendPrompt(id, "$marker run something")

        waitForRow(title, hasContentDescription("Needs attention"))
    }

    @Test
    fun aStoppedLastTurnShowsTheInterruptedBadge() {
        val hold = "$marker-hold"
        Bench.script(marker, hold(hold, after = 1, step = say("Partial", " never")))
        val id = Bench.createSession(title = title)
        App.openSession(id)
        waitForDescription("Message input")
        send("$marker long task")
        Bench.awaitHold(hold)
        compose.onNodeWithContentDescription("Stop").performClick()
        waitForText("Cancelled")

        App.openSessionList()
        refreshList()

        waitForRow(title, hasContentDescription("Last turn did not complete"))
    }

    @Test
    fun sessionsCreatedArchivedOrDeletedElsewhereUpdateTheList() {
        refreshList()
        val created = Bench.createSession(title = title)
        waitForRowInList(title) // no refresh: the server's created event

        Bench.sessionAction(created, "archive")
        waitUntilGone(title)

        Bench.sessionAction(created, "restore")
        refreshList()
        waitForRowInList(title)

        Bench.sessionAction(created, "delete")
        waitUntilGone(title)
    }

    @Test
    fun aSessionRestoredElsewhereReappearsWithoutARefresh() {
        refreshList()
        val id = Bench.createSession(title = title)
        waitForRowInList(title) // the list's socket is live
        Bench.sessionAction(id, "archive")
        waitUntilGone(title)

        Bench.sessionAction(id, "restore")

        waitForRowInList(title)
    }

    @Test
    fun anArchivedSessionCanBeRestored() {
        // The archived screen leaves out sessions without a message.
        Bench.script(marker, say("Something to keep"))
        Bench.createSession(title = title, prompts = listOf("$marker keep this"))
        refreshList()
        waitForRowInList(title)

        rowAction(title, "Archive")
        waitUntilGone(title)

        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Archived sessions").performClick()
        waitForInList(hasText(title)) // archived rows are not clickable, only restorable
        // Scenarios restore what they archive, so ours is the only archived session.
        compose.onAllNodes(hasContentDescription("Restore")).onFirst().performClick()
        waitUntilGone(title)
        compose.onNodeWithContentDescription("Back").performClick()

        waitForRowInList(title)
    }

    @Test
    fun aDeletedSessionIsGoneForGood() {
        Bench.createSession(title = title)
        refreshList()
        waitForRowInList(title)

        rowAction(title, "Delete")
        waitForText("This cannot be undone")
        compose.onAllNodes(hasText("Delete") and hasClickAction()).onFirst().performClick()

        waitUntilGone(title)
        refreshList()
        compose.waitForIdle()
        assertFalse(isShown(title))
    }

    @Test
    fun aForkFromTheListOpensWithTheHistory() {
        Bench.script(marker, say("Original answer"))
        Bench.createSession(title = title, prompts = listOf("$marker original question"))
        refreshList()
        waitForRowInList(title)

        rowAction(title, "Fork session")

        // From the list, the fork lands next to its source and the list stays (ticket 128).
        waitForText("Session forked")
        waitForInList(row("Fork: $title"))
        compose.onAllNodes(row("Fork: $title")).onFirst().performClick()
        waitForText("$marker original question")
        waitForText("Original answer")
        waitForDescription("Message input")
    }

    @Test
    fun theListPagesInOlderSessions() {
        val dir = Bench.createDirectory("paging-$marker")
        val oldest = "Oldest $marker"
        Bench.createSession(title = oldest, cwd = dir)
        repeat(PAGE_SIZE) { Bench.createSession(title = "Filler $it $marker", cwd = dir) }
        refreshList()
        waitForInList(hasText("Filler ${PAGE_SIZE - 1} $marker"))

        compose.waitUntil(30_000) {
            runCatching {
                compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(oldest))
            }
            isShown(oldest)
        }
    }

    @Test
    fun anOldSessionRestoredElsewhereLeavesNoGapInTheOlderPages() {
        val dir = Bench.createDirectory("restore-paging-$marker")
        val oldest = "Oldest $marker"
        val restored = "Restored $marker"
        val between = "Between $marker"
        Bench.createSession(title = oldest, cwd = dir)
        val id = Bench.createSession(title = restored, cwd = dir)
        Bench.createSession(title = between, cwd = dir)
        repeat(PAGE_SIZE) { Bench.createSession(title = "Filler $it $marker", cwd = dir) }
        Bench.sessionAction(id, "archive")
        refreshList()
        waitForInList(hasText("Filler ${PAGE_SIZE - 1} $marker"))
        awaitLiveList()

        Bench.sessionAction(id, "restore")
        // One socket delivers frames in order: this row showing means the restore was handled.
        val after = "After $marker"
        Bench.createSession(title = after, cwd = dir)
        waitForRowInList(after)

        for (older in listOf(between, restored, oldest)) {
            compose.waitUntil(30_000) {
                runCatching {
                    compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(older))
                }
                isShown(older)
            }
        }
    }

    @Test
    fun theGroupedViewGroupsByWorkspaceAndShowsMore() {
        val dir = Bench.createDirectory("group-$marker")
        repeat(GROUP_PAGE_SIZE + 2) { Bench.createSession(title = "Grouped $it $marker", cwd = dir) }
        refreshList()

        compose.onNodeWithContentDescription("Group sessions by workspace").performClick()
        try {
            val header = "group-$marker (${GROUP_PAGE_SIZE + 2})"
            compose.waitUntil(TIMEOUT_MS) {
                runCatching { compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(header)) }
                isShown(header)
            }
            assertFalse(isShown("Grouped 0 $marker")) // the oldest two are behind "Show more"
            // Ours is the newest group, so its "Show more" is the first one.
            val showMore = hasText("Show more") and hasClickAction()
            compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(showMore)
            compose.onAllNodes(showMore).onFirst().performClick()
            compose.waitUntil(TIMEOUT_MS) {
                runCatching { compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Grouped 0 $marker")) }
                isShown("Grouped 0 $marker")
            }
        } finally {
            // The view mode persists: put the flat list back for the other scenarios.
            compose.onNodeWithContentDescription("Show flat session list").performClick()
        }
    }

    // ---------------------------------------------------------------------------------

    /** Pull to refresh, as a user would: the list never refreshes itself. */
    private fun refreshList() {
        waitForDescription("New session")
        // On the screen rather than the list: an empty list has nothing to scroll.
        compose.onAllNodes(isRoot()).onFirst().performTouchInput {
            swipeDown(startY = height * 0.25f, endY = height * 0.9f)
        }
        compose.waitForIdle()
    }

    private fun row(title: String): SemanticsMatcher = hasText(title) and hasClickAction()

    private fun waitForRowInList(title: String) = waitForInList(row(title))

    /** The row of [title] matching [also] itself or in a descendant (the spinner keeps its own node). */
    private fun waitForRow(title: String, also: SemanticsMatcher) =
        waitForInList(row(title) and (also or hasAnyDescendant(also)))

    private fun rowAction(title: String, action: String) {
        compose.onAllNodes(row(title)).onFirst().performTouchInput { longClick() }
        waitForText(action)
        compose.onAllNodes(hasText(action) and hasClickAction()).onFirst().performClick()
    }

    private companion object {
        const val PAGE_SIZE = 50 // the server's default page
        const val GROUP_PAGE_SIZE = 5 // sessions per workspace before "Show more"
    }
}
