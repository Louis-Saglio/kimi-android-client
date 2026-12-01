package fr.louissaglio.kimi.android.navigation

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.core.util.Consumer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navDeepLink
import androidx.navigation.toRoute
import fr.louissaglio.kimi.android.ui.chat.ChatScreen
import fr.louissaglio.kimi.android.ui.chat.CompactionSummaryScreen
import fr.louissaglio.kimi.android.ui.chat.CompactionSummaryStore
import fr.louissaglio.kimi.android.ui.chat.EditDiffScreen
import fr.louissaglio.kimi.android.ui.chat.FileContentRoute
import fr.louissaglio.kimi.android.ui.chat.JobDetailScreen
import fr.louissaglio.kimi.android.ui.chat.SubagentScreen
import fr.louissaglio.kimi.android.ui.chat.SwarmScreen
import fr.louissaglio.kimi.android.ui.chat.ToolContentStore
import fr.louissaglio.kimi.android.ui.chat.TurnChangesRoute
import fr.louissaglio.kimi.android.ui.chat.TurnFileContentRoute
import fr.louissaglio.kimi.android.ui.sessions.ArchivedSessionsScreen
import fr.louissaglio.kimi.android.ui.sessions.SessionsScreen
import fr.louissaglio.kimi.android.ui.search.SearchScreen
import fr.louissaglio.kimi.android.ui.settings.SettingsScreen
import kotlinx.serialization.Serializable

// Type-safe routes (ticket 083): the serializers own the route patterns and the Uri
// encoding — no string templates, navArgument blocks, or hand-rolled Uri.encode.
// ViewModels read the args back with SavedStateHandle.toRoute<T>().

@Serializable
object Sessions

@Serializable
object Settings

/** Read-only archived-session list with per-row Restore (ticket 132); entry from the
 * session list's overflow menu. */
@Serializable
object Archived

/** Message search: global (ticket 146, entry from the session list's top bar) or
 * scoped to one session (ticket 147, entry from the chat's top bar — the title rides
 * along so the scoped screen can name its scope before any fetch). */
@Serializable
data class Search(val sessionId: String? = null, val sessionTitle: String? = null)

/** title/cwd ride along as optional query args so the chat top bar can show the
 * label the session list already had, before the session fetch lands. */
@Serializable
data class Chat(val sessionId: String, val title: String? = null, val cwd: String? = null)

/** Read-only sub-agent stream page (ticket 045); both ids reach the ViewModel
 * through its SavedStateHandle. */
@Serializable
data class Subagent(val sessionId: String, val subagentId: String)

/** One `AgentSwarm` call's roster screen (ticket 134): ids only — the member list
 * and the swarm's label read live from the SubagentStreamStore. */
@Serializable
data class Swarm(val sessionId: String, val toolCallId: String)

/** Background-bash job detail page (ticket 096): information, live output tail and
 * the Stop action; both ids reach the ViewModel through its SavedStateHandle. The
 * timeout budget and the timed-out flag (ticket 097) ride as optional arguments —
 * REST never exposes the timeout and collapses `timed_out` to `failed`, so the chat
 * resolves them from its own state at navigation time; absent (deep link, unknown
 * row), the screen falls back to plain elapsed and "failed". The description and
 * command ride along the same way (the tapped row already carries the call input),
 * so the title and the Command section render before the task's frame lands; a frame
 * carrying them overwrites both. [ownerAgentId] (ticket 098) selects the data mode:
 * null/"main" is the frame-backed mode (the session socket's task record, Stop via
 * `task.stop` — ticket 179); a sub-agent id is the store-backed mode — a
 * sub-agent-owned task gets its status from the SubagentStreamStore's records (no
 * output, no Stop). */
@Serializable
data class JobDetail(
    val sessionId: String,
    val taskId: String,
    val budgetSeconds: Int? = null,
    val budgetIsDefault: Boolean = false,
    val timedOut: Boolean = false,
    val description: String? = null,
    val command: String? = null,
    val ownerAgentId: String? = null,
)

/** The Edit call's unified diff screen (ticket 119): only the tool call id rides
 * the route — the payload itself (potentially large old/new strings) goes through
 * the process-lifetime [ToolContentStore], staged by the navigating tap and
 * consumed by the screen's ViewModel. */
@Serializable
data class EditDiff(val toolCallId: String)

/** The Read/Write file content screen (ticket 120): same shape as [EditDiff] — only
 * the tool call id rides the route; the payload and the call's output snapshot go
 * through the [ToolContentStore]. */
@Serializable
data class FileContent(val toolCallId: String)

/** The compaction summary screen (ticket 130): same shape as [FileContent] — only the
 * divider id rides the route; the summary markdown goes through the
 * [CompactionSummaryStore]. */
@Serializable
data class CompactionSummary(val dividerId: String)

/** One turn's file-changes list (ticket 149): the turn id is the main agent's
 * 0-based turn index — the transcript ordinal — resolved by the chat at navigation
 * time; the list itself is fetched from the file-history route, nothing is staged. */
@Serializable
data class TurnChanges(val sessionId: String, val turnId: Int)

/** One file's before/after viewer for a turn (ticket 150), opened from the
 * [TurnChanges] list: ids plus the file's server-local absolute path — the content
 * route's query param — so the screen can fetch both phases without staging. */
@Serializable
data class TurnFileContent(val sessionId: String, val turnId: Int, val path: String)

/** Links that open the app on a screen: `kimi-code://sessions` (the session list) and
 * `kimi-code://session/<id>` (that session's chat, with the list below it). Another
 * app, a notification or a test can open a session directly. */
const val SESSIONS_LINK = "kimi-code://sessions"
const val SESSION_LINK_BASE = "kimi-code://session"

@Composable
fun KimiNavHost(toolContentStore: ToolContentStore, compactionSummaryStore: CompactionSummaryStore) {
    val navController = rememberNavController()
    // The activity is singleTop: a link opened while the app runs arrives here. It
    // replaces the whole back stack in place (the CLEAR_TASK flags), instead of
    // restarting the activity as a NEW_TASK-only deep link would.
    val activity = LocalActivity.current as? ComponentActivity
    DisposableEffect(activity, navController) {
        val onLink = Consumer<Intent> { intent ->
            if (intent.data != null) {
                navController.handleDeepLink(
                    Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                )
            }
        }
        activity?.addOnNewIntentListener(onLink)
        onDispose { activity?.removeOnNewIntentListener(onLink) }
    }
    NavHost(navController = navController, startDestination = Sessions) {
        composable<Sessions>(deepLinks = listOf(navDeepLink { uriPattern = SESSIONS_LINK })) { entry ->
            // The nav-result flag the archived screen sets when a restore succeeds
            // (ticket 132): rides the list entry's SavedStateHandle, so it survives
            // until the list is back on top, where the screen consumes it into the
            // heal refresh.
            val restoredFromArchive by entry.savedStateHandle
                .getStateFlow(KEY_RESTORED_FROM_ARCHIVE, false)
                .collectAsStateWithLifecycle()
            SessionsScreen(
                onNavigateToSettings = { navController.navigate(Settings) },
                onNavigateToArchived = { navController.navigate(Archived) },
                onNavigateToSearch = { navController.navigate(Search()) },
                restoredFromArchive = restoredFromArchive,
                onRestoredFromArchiveConsumed = {
                    entry.savedStateHandle[KEY_RESTORED_FROM_ARCHIVE] = false
                },
                // launchSingleTop: a fast double-tap must not stack the destination (071).
                onNavigateToChat = { session ->
                    navController.navigate(Chat(session.id, session.title, session.cwd)) {
                        launchSingleTop = true
                    }
                },
            )
        }
        composable<Settings> {
            SettingsScreen(onNavigateBack = { navController.popBackStack() })
        }
        composable<Archived> {
            ArchivedSessionsScreen(
                onNavigateBack = { navController.popBackStack() },
                onSessionRestored = {
                    navController.previousBackStackEntry
                        ?.savedStateHandle
                        ?.set(KEY_RESTORED_FROM_ARCHIVE, true)
                },
            )
        }
        composable<Search> { entry ->
            val route = entry.toRoute<Search>()
            SearchScreen(
                onNavigateBack = { navController.popBackStack() },
                // A hit opens its session's chat; jump-to-message is out of scope.
                // Scoped (ticket 147): every hit is the current session's, and the
                // chat is right below — a tap just returns to it.
                onOpenSession = { hit ->
                    if (route.sessionId != null) {
                        navController.popBackStack()
                    } else {
                        navController.navigate(Chat(hit.sessionId, hit.sessionTitle)) {
                            launchSingleTop = true
                        }
                    }
                },
            )
        }
        // sessionId/title/cwd reach the ViewModel through its SavedStateHandle;
        // the screen itself needs nothing from the route.
        composable<Chat>(deepLinks = listOf(navDeepLink<Chat>(basePath = SESSION_LINK_BASE))) { entry ->
            // Ticket 158: a sub-agent page's Continue pops back with the composer
            // prefill riding this entry's SavedStateHandle (the 132 nav-result
            // pattern); the screen consumes it once into the composer's text.
            val resumePrefill by entry.savedStateHandle
                .getStateFlow<String?>(KEY_RESUME_PREFILL, null)
                .collectAsStateWithLifecycle()
            ChatScreen(
                onNavigateBack = { navController.popBackStack() },
                resumePrefill = resumePrefill,
                onResumePrefillConsumed = { entry.savedStateHandle[KEY_RESUME_PREFILL] = null },
                onNavigateToSubagent = { sessionId, subagentId ->
                    navController.navigate(Subagent(sessionId, subagentId)) {
                        launchSingleTop = true
                    }
                },
                onNavigateToSwarm = { sessionId, toolCallId ->
                    navController.navigate(Swarm(sessionId, toolCallId)) {
                        launchSingleTop = true
                    }
                },
                onNavigateToJob = { sessionId, taskId, budgetSeconds, budgetIsDefault, timedOut, description, command ->
                    navController.navigate(
                        JobDetail(sessionId, taskId, budgetSeconds, budgetIsDefault, timedOut, description, command),
                    ) {
                        launchSingleTop = true
                    }
                },
                onNavigateToEditDiff = { toolCallId, payload ->
                    toolContentStore.put(toolCallId, payload)
                    navController.navigate(EditDiff(toolCallId)) {
                        launchSingleTop = true
                    }
                },
                onNavigateToFileContent = { toolCallId, payload, output ->
                    toolContentStore.put(toolCallId, payload, output)
                    navController.navigate(FileContent(toolCallId)) {
                        launchSingleTop = true
                    }
                },
                // Ticket 127/133: the fork opens as a new Chat on top — back returns
                // to the source session. Never launchSingleTop here: Chat→Chat is a
                // same-destination navigation, so singleTop would recreate the top
                // entry with the SAME id, retain the old ChatViewModel, and keep
                // showing the source session.
                onNavigateToChat = { session ->
                    navController.navigate(Chat(session.id, session.title, session.cwd))
                },
                // Ticket 149: the overflow's "Files changed" opens the turn's list.
                onNavigateToTurnChanges = { sessionId, turnId ->
                    navController.navigate(TurnChanges(sessionId, turnId)) {
                        launchSingleTop = true
                    }
                },
                // Ticket 147: the top bar's magnifier opens the search screen scoped
                // to this session.
                onNavigateToSearch = { sessionId, sessionTitle ->
                    navController.navigate(Search(sessionId, sessionTitle)) {
                        launchSingleTop = true
                    }
                },
                // Ticket 130: a done compaction divider stages its summary and opens
                // the screen — no summary, no navigation (the row is not clickable then).
                onOpenCompactionSummary = { divider ->
                    divider.summary?.let { summary ->
                        compactionSummaryStore.put(
                            divider.id,
                            CompactionSummaryStore.Entry(
                                summary = summary,
                                tokensBefore = divider.tokensBefore,
                                tokensAfter = divider.tokensAfter,
                            ),
                        )
                        navController.navigate(CompactionSummary(divider.id)) {
                            launchSingleTop = true
                        }
                    }
                },
            )
        }
        composable<Subagent> { entry ->
            // Nested sub-agents (ticket 071): the page can navigate one level deeper,
            // into another sub-agent of the SAME session (from this entry's route).
            val route = entry.toRoute<Subagent>()
            SubagentScreen(
                onNavigateBack = { navController.popBackStack() },
                onOpenSubagent = { subagentId ->
                    navController.navigate(Subagent(route.sessionId, subagentId)) {
                        launchSingleTop = true
                    }
                },
                // The page's background bash jobs are owned by its sub-agent
                // (ticket 098): the owner stamp puts the job screen in its
                // store-backed mode.
                onNavigateToJob = { sessionId, taskId, budgetSeconds, budgetIsDefault, timedOut, description, command ->
                    navController.navigate(
                        JobDetail(
                            sessionId, taskId, budgetSeconds, budgetIsDefault, timedOut,
                            description, command, ownerAgentId = route.subagentId,
                        ),
                    ) {
                        launchSingleTop = true
                    }
                },
                // Same store hand-off as the chat's Edit rows (ticket 119).
                onNavigateToEditDiff = { toolCallId, payload ->
                    toolContentStore.put(toolCallId, payload)
                    navController.navigate(EditDiff(toolCallId)) {
                        launchSingleTop = true
                    }
                },
                // Same store hand-off as the chat's Read/Write rows (ticket 120).
                onNavigateToFileContent = { toolCallId, payload, output ->
                    toolContentStore.put(toolCallId, payload, output)
                    navController.navigate(FileContent(toolCallId)) {
                        launchSingleTop = true
                    }
                },
                // Ticket 158: Continue pops back to the chat, the composer prefill
                // riding the chat entry's SavedStateHandle (the 132 nav-result
                // pattern).
                onContinueWithResume = { prefill ->
                    navController.previousBackStackEntry?.savedStateHandle?.set(KEY_RESUME_PREFILL, prefill)
                    navController.popBackStack()
                },
            )
        }
        composable<JobDetail> {
            JobDetailScreen(onNavigateBack = { navController.popBackStack() })
        }
        composable<Swarm> { entry ->
            // A member row opens the member's own sub-agent page (ticket 134 → 045's
            // screen) of the SAME session (from this entry's route).
            val route = entry.toRoute<Swarm>()
            SwarmScreen(
                onNavigateBack = { navController.popBackStack() },
                onOpenSubagent = { subagentId ->
                    navController.navigate(Subagent(route.sessionId, subagentId)) {
                        launchSingleTop = true
                    }
                },
            )
        }
        composable<EditDiff> {
            EditDiffScreen(onNavigateBack = { navController.popBackStack() })
        }
        composable<FileContent> { backStackEntry ->
            val route = backStackEntry.toRoute<FileContent>()
            // No ViewModel for this static snapshot screen (ticket 120): the staged
            // entry is consumed once per destination instance — the remember is what
            // keeps later recompositions from re-consuming an already-served id. A
            // recreation after the store lost the entry (process death with this
            // screen on top) finds nothing and renders the missing-content state —
            // the Edit diff screen's store-miss recovery.
            val staged = remember { toolContentStore.consume(route.toolCallId) }
            FileContentRoute(route.toolCallId, staged, onNavigateBack = { navController.popBackStack() })
        }
        composable<CompactionSummary> { backStackEntry ->
            val route = backStackEntry.toRoute<CompactionSummary>()
            // Same static-snapshot contract as FileContent (ticket 130): consume once
            // into a remember — a bare call would re-consume to null on the next
            // recomposition.
            val staged = remember { compactionSummaryStore.consume(route.dividerId) }
            CompactionSummaryScreen(staged, onNavigateBack = { navController.popBackStack() })
        }
        composable<TurnChanges> { entry ->
            val route = entry.toRoute<TurnChanges>()
            TurnChangesRoute(
                onNavigateBack = { navController.popBackStack() },
                // Ticket 150: a comparable row opens the file's before/after viewer.
                onOpenFile = { change ->
                    navController.navigate(TurnFileContent(route.sessionId, route.turnId, change.path)) {
                        launchSingleTop = true
                    }
                },
            )
        }
        composable<TurnFileContent> {
            TurnFileContentRoute(onNavigateBack = { navController.popBackStack() })
        }
    }
}

/** Nav-result flag for the archived screen's restores (ticket 132), keyed on the
 * session list entry's SavedStateHandle. */
private const val KEY_RESTORED_FROM_ARCHIVE = "restored_from_archive"

/** Nav-result composer prefill from a sub-agent page's Continue (ticket 158),
 * keyed on the chat entry's SavedStateHandle. */
private const val KEY_RESUME_PREFILL = "resume_prefill"
