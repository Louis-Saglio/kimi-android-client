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
import fr.louissaglio.kimi.android.data.sessions.Session
import fr.louissaglio.kimi.android.data.sessions.SessionWorktree
import fr.louissaglio.kimi.android.ui.chat.ChatItem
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

@Serializable
object Sessions

@Serializable
object Settings

@Serializable
object Archived

/** [sessionId] null searches every session. [sessionTitle] names the scope before any fetch. */
@Serializable
data class Search(val sessionId: String? = null, val sessionTitle: String? = null)

/** [title] and [cwd] label the top bar before the session fetch lands;
 * [preparingWorktree] says the worktree setup runs, so a prompt sent before that fetch
 * is known to be held. */
@Serializable
data class Chat(
    val sessionId: String,
    val title: String? = null,
    val cwd: String? = null,
    val preparingWorktree: Boolean = false,
)

private fun Session.toChat(): Chat =
    Chat(id, title, cwd, preparingWorktree = worktree?.setup == SessionWorktree.Setup.Running)

@Serializable
data class Subagent(val sessionId: String, val subagentId: String)

@Serializable
data class Swarm(val sessionId: String, val toolCallId: String)

/**
 * The chat passes the budget and [timedOut] from its own state: no frame carries the
 * timeout. [description] and [command] let the page render before the task's frame
 * lands. [ownerAgentId] null or "main" is a main-agent task; a sub-agent id is a task of
 * that agent, shown without output and without Stop.
 */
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

/** The payloads, possibly large, go through a store rather than the route: this one
 * through [ToolContentStore], [FileContent]'s too, [CompactionSummary]'s through
 * [CompactionSummaryStore]. */
@Serializable
data class EditDiff(val toolCallId: String)

@Serializable
data class FileContent(val toolCallId: String)

@Serializable
data class CompactionSummary(val dividerId: String)

/** [turnNumber] is the turn's `turn_number`, not its `ordinal`. */
@Serializable
data class TurnChanges(val sessionId: String, val turnNumber: Int)

/** [path] is absolute on the server. */
@Serializable
data class TurnFileContent(val sessionId: String, val turnNumber: Int, val path: String)

/** `kimi-code://session/<id>` opens that session's chat with the list below it. */
const val SESSIONS_LINK = "kimi-code://sessions"
const val SESSION_LINK_BASE = "kimi-code://session"

@Composable
fun KimiNavHost(toolContentStore: ToolContentStore, compactionSummaryStore: CompactionSummaryStore) {
    val navController = rememberNavController()
    // The activity is singleTop, so a link opened while the app runs arrives here.
    // CLEAR_TASK replaces the back stack in place; NEW_TASK alone would restart the activity.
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
    val openCompactionSummary: (ChatItem.CompactionDivider) -> Unit = remember(navController, compactionSummaryStore) {
        { divider ->
            divider.summary?.let { summary ->
                compactionSummaryStore.put(
                    divider.id,
                    CompactionSummaryStore.Entry(
                        summary = summary,
                        tokensBefore = divider.tokensBefore,
                        tokensAfter = divider.tokensAfter,
                        compactedCount = divider.compactedCount,
                    ),
                )
                navController.navigate(CompactionSummary(divider.id)) {
                    launchSingleTop = true
                }
            }
        }
    }
    NavHost(navController = navController, startDestination = Sessions) {
        composable<Sessions>(deepLinks = listOf(navDeepLink { uriPattern = SESSIONS_LINK })) { entry ->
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
                // launchSingleTop: a fast double-tap must not stack the destination.
                onNavigateToChat = { session ->
                    navController.navigate(session.toChat()) {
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
                // A hit opens its session, not the message. A scoped search's session
                // is the chat right below.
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
        composable<Chat>(deepLinks = listOf(navDeepLink<Chat>(basePath = SESSION_LINK_BASE))) { entry ->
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
                // No launchSingleTop: on Chat→Chat it would keep the top entry and its
                // ChatViewModel, which would go on showing the source session.
                onNavigateToChat = { session ->
                    navController.navigate(session.toChat())
                },
                onNavigateToTurnChanges = { sessionId, turnNumber ->
                    navController.navigate(TurnChanges(sessionId, turnNumber)) {
                        launchSingleTop = true
                    }
                },
                onNavigateToSearch = { sessionId, sessionTitle ->
                    navController.navigate(Search(sessionId, sessionTitle)) {
                        launchSingleTop = true
                    }
                },
                onOpenCompactionSummary = openCompactionSummary,
            )
        }
        composable<Subagent> { entry ->
            val route = entry.toRoute<Subagent>()
            SubagentScreen(
                onNavigateBack = { navController.popBackStack() },
                onOpenSubagent = { subagentId ->
                    navController.navigate(Subagent(route.sessionId, subagentId)) {
                        launchSingleTop = true
                    }
                },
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
                onContinueWithResume = { prefill ->
                    navController.previousBackStackEntry?.savedStateHandle?.set(KEY_RESUME_PREFILL, prefill)
                    navController.popBackStack()
                },
                onOpenCompactionSummary = openCompactionSummary,
            )
        }
        composable<JobDetail> {
            JobDetailScreen(onNavigateBack = { navController.popBackStack() })
        }
        composable<Swarm> { entry ->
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
            // consume() serves an entry once: without remember, the next recomposition
            // would get null. After process death the store is empty and the screen shows
            // its missing-content state.
            val staged = remember { toolContentStore.consume(route.toolCallId) }
            FileContentRoute(route.toolCallId, staged, onNavigateBack = { navController.popBackStack() })
        }
        composable<CompactionSummary> { backStackEntry ->
            val route = backStackEntry.toRoute<CompactionSummary>()
            val staged = remember { compactionSummaryStore.consume(route.dividerId) }
            CompactionSummaryScreen(staged, onNavigateBack = { navController.popBackStack() })
        }
        composable<TurnChanges> { entry ->
            val route = entry.toRoute<TurnChanges>()
            TurnChangesRoute(
                onNavigateBack = { navController.popBackStack() },
                onOpenFile = { change ->
                    navController.navigate(TurnFileContent(route.sessionId, route.turnNumber, change.path)) {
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

private const val KEY_RESTORED_FROM_ARCHIVE = "restored_from_archive"

private const val KEY_RESUME_PREFILL = "resume_prefill"
