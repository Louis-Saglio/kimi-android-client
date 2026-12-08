package fr.louissaglio.kimi.android.e2e

import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import fr.louissaglio.kimi.android.e2e.Model.bash
import fr.louissaglio.kimi.android.e2e.Model.hold
import fr.louissaglio.kimi.android.e2e.Model.say
import org.junit.Assert.assertEquals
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
    fun aSessionJustCreatedReadsAsNowWhenTheDeviceClockLags() {
        withDeviceClockBehind {
            Bench.createSession(title = title, cwd = Bench.createDirectory("lag-$marker"))
            refreshList()

            waitForRow(title, hasText("lag-$marker · 0 minutes ago"))
        }
    }

    @Test
    fun aSessionJustArchivedReadsAsNowWhenTheDeviceClockLags() {
        // The archived screen leaves out sessions without a message.
        Bench.script(marker, say("Something to keep"))
        val id = Bench.createSession(title = title, prompts = listOf("$marker keep this"))
        withDeviceClockBehind {
            Bench.sessionAction(id, "archive")
            try {
                compose.onNodeWithContentDescription("More options").performClick()
                compose.onNodeWithText("Archived sessions").performClick()

                waitForInList(hasText(title))
                waitForInList(hasText("Archived 0 minutes ago", substring = true))
            } finally {
                Bench.sessionAction(id, "restore") // the archived scenarios expect ours alone there
            }
        }
    }

    @Test
    fun anUntitledSessionIsNamedAfterItsWorkspaceFolder() {
        val folder = "untitled-$marker"
        val id = Bench.createSession(cwd = Bench.createDirectory(folder))

        refreshList()
        waitForRow(folder)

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
        waitForText(long.take(20))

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
        waitForRow(title)

        Bench.sendPrompt(id, "$marker work elsewhere")
        Bench.awaitHold(hold)
        waitForRow(title, hasContentDescription("Session running"))
        Bench.releaseHold(hold)

        waitForRow(title, hasContentDescription("Session has unread activity"))
    }

    @Test
    fun aServerChangedInSettingsShowsItsUnreadDots() {
        // The same server through another URL: the list's cache and unread marks are
        // keyed by the URL as typed.
        saveServer(Bench.info.serverUrl + "/")
        try {
            val hold = "$marker-hold"
            Bench.script(marker, hold(hold, after = 1, step = say("Busy", " then done")))
            val id = Bench.createSession(title = title)
            refreshList()
            waitForRow(title)

            Bench.sendPrompt(id, "$marker work elsewhere")
            Bench.awaitHold(hold)
            waitForRow(title, hasContentDescription("Session running"))
            Bench.releaseHold(hold)

            waitForRow(title, hasContentDescription("Session has unread activity"))
        } finally {
            App.openSessionList()
            saveServer(Bench.info.serverUrl)
        }
    }

    @Test
    fun aTurnReadInTheChatLeavesNoUnreadDot() {
        val hold = "$marker-hold"
        Bench.script(marker, hold(hold, after = 1, step = say("Busy", " then read")))
        val id = Bench.createSession(title = title)
        refreshList()
        waitForRow(title)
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
        waitForRow(title)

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
        waitForRow(title) // no refresh: the server's created event

        Bench.sessionAction(created, "archive")
        waitUntilGone(title)

        Bench.sessionAction(created, "restore")
        refreshList()
        waitForRow(title)

        Bench.sessionAction(created, "delete")
        waitUntilGone(title)
    }

    @Test
    fun aSessionRestoredElsewhereReappearsWithoutARefresh() {
        refreshList()
        val id = Bench.createSession(title = title)
        waitForRow(title) // the list's socket is live
        Bench.sessionAction(id, "archive")
        waitUntilGone(title)

        Bench.sessionAction(id, "restore")

        waitForRow(title)
    }

    @Test
    fun aSessionCreatedElsewhereShowsAtTheTopOfTheList() {
        refreshList()
        awaitLiveList() // scrolls to its rows, the newest: the list shows its top

        Bench.createSession(title = title)

        waitForRow(title)
        compose.onAllNodes(row(title)).onFirst().assertIsDisplayed()
    }

    @Test
    fun aSessionCreatedElsewhereLeavesAScrolledListInPlace() {
        val dir = Bench.createDirectory("scrolled-$marker")
        val ids = List(FILLER_ROWS) { Bench.createSession(title = "Filler $it $marker", cwd = dir) }
        refreshList()
        awaitLiveList()
        val anchor = "Filler 2 $marker"
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(row(anchor))
        val top = compose.onAllNodes(row(anchor)).onFirst().fetchSemanticsNode().boundsInRoot.top

        val created = "Created $marker"
        Bench.createSession(title = created)
        // One socket delivers frames in order: the rename showing means the insert was handled.
        val renamed = "Renamed $marker"
        Bench.renameSession(ids[2], renamed)
        waitForRow(renamed)

        assertEquals(top, compose.onAllNodes(row(renamed)).onFirst().fetchSemanticsNode().boundsInRoot.top, 1f)
        assertFalse(isShown(created))
        waitForRowInList(created)
    }

    /** On the server's default session index, whose list can leave out a new workspace's
     * session for up to a minute. Nothing opens or reads the session first: a subscribe or
     * a `GET` of it puts it back in the server's list. */
    @Test
    fun aSessionCreatedElsewhereInANewFolderSurvivesARefreshWhileTheServerIndexLags() {
        Bench.ensureWorkspaces(INDEXED_WORKSPACES)
        // The bench's own workspace exists before the restart, so the list's probes create
        // no workspace whose re-projection would hold back the first attempt's.
        Bench.createSession(title = title)
        // The index reconciles a minute after the server starts: the lag holds until then.
        Bench.restartServer(sessionIndex = true)
        try {
            refreshList()
            awaitLiveList()
            val (dir, left) = createSessionsUntilTheServerLeavesOneOut()

            // The list's socket is closed while Settings shows: only the refresh brings it.
            val witness = "Witness $marker"
            openSettings()
            waitForDescription("Back")
            compose.waitForIdle()
            Bench.createSession(title = witness)
            compose.onNodeWithContentDescription("Back").performClick()
            check(Bench.listedSessions(dir) == 0) { "the server lists the session again: a refresh would meet no lag" }
            refreshList()
            waitForRowInList(witness)

            waitForRowInList(left)
            // The app's read of the kept session puts it back in the server's list.
            eventually { Bench.listedSessions(dir) == 1 }
        } finally {
            Bench.restartServer()
        }
    }

    @Test
    fun anArchivedSessionCanBeRestored() {
        // The archived screen leaves out sessions without a message.
        Bench.script(marker, say("Something to keep"))
        Bench.createSession(title = title, prompts = listOf("$marker keep this"))
        refreshList()
        waitForRow(title)

        rowAction(title, "Archive")
        waitUntilGone(title)

        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Archived sessions").performClick()
        waitForInList(hasText(title)) // archived rows are not clickable, only restorable
        // Scenarios restore what they archive, so ours is the only archived session.
        compose.onAllNodes(hasContentDescription("Restore")).onFirst().performClick()
        waitUntilGone(title)
        compose.onNodeWithContentDescription("Back").performClick()

        waitForRow(title)
    }

    @Test
    fun aDeletedSessionIsGoneForGood() {
        Bench.createSession(title = title)
        refreshList()
        waitForRow(title)

        rowAction(title, "Delete")
        waitForText("This cannot be undone")
        compose.onAllNodes(hasText("Delete") and hasClickAction()).onFirst().performClick()

        waitUntilGone(title)
        refreshList()
        compose.waitForIdle()
        assertFalse(isShown(title))
    }

    @Test
    fun aWorktreeSessionIsDeletedWithItsWorktreeAndBranch() {
        val repo = Bench.createDirectory("wt-$marker", git = true)
        val id = Bench.createSession(title = title, cwd = repo, worktreeBranch = "main")
        val worktree = Bench.readyWorktree(id)
        refreshList()
        waitForRow(title)
        val answered = Bench.answeredCount()

        rowAction(title, "Delete")
        waitForText("Also remove its worktree")
        compose.onNode(removeWorktreeOption).assertIsOn()
        compose.onNode(deleteBranchOption(worktree.branch)).assertIsOff().performClick()
        compose.onNode(deleteBranchOption(worktree.branch)).assertIsOn()
        compose.onAllNodes(hasText("Delete") and hasClickAction()).onFirst().performClick()

        waitUntilGone(title)
        eventually { Bench.answeredSince(answered).any { it.endsWith("$id:delete") } }
        assertEquals(Bench.WorktreeState(directory = false, branch = false), Bench.worktreeState(repo, worktree))
        compose.waitForIdle()
        assertFalse(isShown("Session deleted"))
    }

    @Test
    fun aWorktreeSessionDeletedWithoutItsWorktreeLeavesItOnDisk() {
        val repo = Bench.createDirectory("wt-$marker", git = true)
        val id = Bench.createSession(title = title, cwd = repo, worktreeBranch = "main")
        val worktree = Bench.readyWorktree(id)
        refreshList()
        waitForRow(title)
        val answered = Bench.answeredCount()

        rowAction(title, "Delete")
        waitForText("Also remove its worktree")
        compose.onNode(removeWorktreeOption).performClick()
        compose.onNode(removeWorktreeOption).assertIsOff()
        // The server deletes the branch only with the worktree.
        compose.onNode(deleteBranchOption(worktree.branch)).assertIsOff().assertIsNotEnabled()
        compose.onAllNodes(hasText("Delete") and hasClickAction()).onFirst().performClick()

        waitUntilGone(title)
        eventually { Bench.answeredSince(answered).any { it.endsWith("$id:delete") } }
        assertEquals(Bench.WorktreeState(directory = true, branch = true), Bench.worktreeState(repo, worktree))
    }

    @Test
    fun aWorktreeAnotherSessionWorksInIsKeptAndTheListSaysSo() {
        val repo = Bench.createDirectory("wt-$marker", git = true)
        val worktree = Bench.readyWorktree(Bench.createSession(title = title, cwd = repo, worktreeBranch = "main"))
        val other = Bench.createSession(cwd = worktree.path)
        try {
            refreshList()
            waitForRow(title)

            rowAction(title, "Delete")
            waitForText("Also remove its worktree")
            compose.onAllNodes(hasText("Delete") and hasClickAction()).onFirst().performClick()

            waitUntilGone(title)
            waitForText("Session deleted. Its worktree is kept: another session works in it.")
            assertEquals(Bench.WorktreeState(directory = true, branch = true), Bench.worktreeState(repo, worktree))
        } finally {
            Bench.sessionAction(other, "delete")
        }
    }

    @Test
    fun aForkFromTheListOpensWithTheHistory() {
        Bench.script(marker, say("Original answer"))
        Bench.createSession(title = title, prompts = listOf("$marker original question"))
        refreshList()
        waitForRow(title)

        rowAction(title, "Fork session")

        // From the list, the fork lands next to its source and the list stays.
        waitForText("Session forked")
        waitForRow("Fork: $title")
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
        waitForText("Filler ${PAGE_SIZE - 1} $marker")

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
        waitForText("Filler ${PAGE_SIZE - 1} $marker")
        awaitLiveList()

        Bench.sessionAction(id, "restore")
        // One socket delivers frames in order: this row showing means the restore was handled.
        val after = "After $marker"
        Bench.createSession(title = after, cwd = dir)
        waitForRow(after)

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

        inGroupedView {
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
        }
    }

    @Test
    fun aSessionCreatedFromTheGroupedViewInANewFolderShowsUnderANewGroup() {
        val folder = "new-group-$marker"
        val dir = Bench.createDirectory(folder)
        Bench.createSession(title = title)

        inGroupedView {
            // The grouped load has landed: a create before it would come back with it.
            waitForRowInList(title)
            compose.onNodeWithContentDescription("New session").performClick()
            compose.onAllNodes(hasSetTextAction() and hasAnyAncestor(isDialog())).onFirst()
                .performTextReplacement(dir)
            compose.onNodeWithText("Create").performClick()
            waitForDescription("Message input")
            compose.onNodeWithContentDescription("Back").performClick()

            // No refresh: the list loads nothing when it shows again.
            waitForInList(hasText("$folder (1)"))
        }
    }

    /** As [aSessionCreatedElsewhereInANewFolderSurvivesARefreshWhileTheServerIndexLags],
     * in the grouped view, whose answer leaves out the new workspace's whole group. */
    @Test
    fun aSessionCreatedElsewhereInANewFolderKeepsItsGroupThroughARefreshWhileTheServerIndexLags() {
        Bench.ensureWorkspaces(INDEXED_WORKSPACES)
        // The restarted index lists this session's workspace: its row showing means the
        // grouped load has landed, and the list's probes go into its group. Created after
        // the fillers, its group is in the server's first page of groups.
        Bench.createSession(title = title)
        Bench.restartServer(sessionIndex = true)
        try {
            inGroupedView {
                waitForRowInList(title)
                awaitLiveList()
                val (dir, left) = createSessionsUntilTheServerLeavesOneOut(grouped = true)

                val witness = "Witness $marker"
                openSettings()
                waitForDescription("Back")
                compose.waitForIdle()
                Bench.createSession(title = witness)
                compose.onNodeWithContentDescription("Back").performClick()
                check(Bench.listedSessions(dir, grouped = true) == 0) {
                    "the server's grouped answer holds the session again: a refresh would meet no lag"
                }
                refreshList()
                waitForRowInList(witness)

                waitForInList(hasText("${dir.substringAfterLast('/')} (1)"))
                waitForRowInList(left)
                eventually { Bench.listedSessions(dir, grouped = true) == 1 }
            }
        } finally {
            Bench.restartServer()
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

    /** The view mode persists: [block] ends on the flat list again, for the other scenarios. */
    private fun inGroupedView(block: () -> Unit) {
        compose.onNodeWithContentDescription("Group sessions by workspace").performClick()
        try {
            block()
        } finally {
            compose.onNodeWithContentDescription("Show flat session list").performClick()
        }
    }

    /**
     * Creates sessions elsewhere, each in a new folder, until the server's list ([grouped]:
     * its grouped answer) leaves one out; returns that session's folder and title.
     *
     * A new workspace makes the index re-project from a scan that misses its session. The
     * session drops out only when the index's write-behind queue, which flushes on a 100 ms
     * tick, has put it in the old generation before the new one is published: a race inside
     * the server that a client can neither watch nor order. An attempt wins it about one
     * time in two; the [INDEXED_WORKSPACES] fillers lengthen the re-projection, which widens
     * the window.
     */
    private fun createSessionsUntilTheServerLeavesOneOut(grouped: Boolean = false): Pair<String, String> {
        repeat(INDEX_ATTEMPTS) { attempt ->
            val dir = Bench.createDirectory("indexed-$attempt-$marker")
            val title = "Indexed $attempt $marker"
            Bench.createSession(title = title, cwd = dir)
            waitForRow(title)
            val left = runCatching { eventually(INDEX_LAG_ONSET_MS) { Bench.listedSessions(dir, grouped) == 0 } }
            if (left.isSuccess) return dir to title
        }
        error("the server listed all of $INDEX_ATTEMPTS sessions created in new folders")
    }

    /**
     * Runs [block] with the device's clock half a minute behind the bench server's, which
     * runs on the emulator's host and shares its clock: what the server stamps now is then
     * in the device's future.
     */
    private fun withDeviceClockBehind(block: () -> Unit) {
        val autoTime = shell("settings get global auto_time").trim()
        shell("settings put global auto_time 0")
        val before = System.currentTimeMillis()
        shell("cmd alarm set-time ${before - CLOCK_LAG_MS}")
        try {
            check(System.currentTimeMillis() < before) { "the device's clock did not move back" }
            block()
        } finally {
            shell("cmd alarm set-time ${System.currentTimeMillis() + CLOCK_LAG_MS}")
            shell("settings put global auto_time $autoTime")
        }
    }

    private fun shell(command: String): String {
        val output = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(output).bufferedReader().use { it.readText() }
    }

    private fun row(title: String): SemanticsMatcher = hasText(title) and hasClickAction()

    /** Scrolling to it: for a row that can be out of view. */
    private fun waitForRowInList(title: String) = waitForInList(row(title))

    /** On screen as it is: a row created while the list shows its top shows there. */
    private fun waitForRow(title: String) {
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(row(title)).fetchSemanticsNodes().isNotEmpty() }
    }

    /** The row of [title] matching [also] itself or in a descendant (the spinner keeps its own node). */
    private fun waitForRow(title: String, also: SemanticsMatcher) {
        val matcher = row(title) and (also or hasAnyDescendant(also))
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }

    private val removeWorktreeOption = hasText("Also remove its worktree") and isToggleable()

    private fun deleteBranchOption(branch: String) = hasText("Also delete branch $branch") and isToggleable()

    private fun rowAction(title: String, action: String) {
        compose.onAllNodes(row(title)).onFirst().performTouchInput { longClick() }
        waitForText(action)
        compose.onAllNodes(hasText(action) and hasClickAction()).onFirst().performClick()
    }

    private companion object {
        const val PAGE_SIZE = 50 // the server's default page
        const val GROUP_PAGE_SIZE = 5 // sessions per workspace before "Show more"
        const val FILLER_ROWS = 30 // more than a screen holds
        const val CLOCK_LAG_MS = 30_000L // within the minute the app reads as now
        const val INDEXED_WORKSPACES = 100
        const val INDEX_ATTEMPTS = 10
        // The index reconciles a minute after the server starts and puts the session back:
        // the attempts and the checks after them fit in that minute.
        const val INDEX_LAG_ONSET_MS = 3_000L
    }
}
