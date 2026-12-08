package fr.louissaglio.kimi.android.e2e

import androidx.test.platform.app.InstrumentationRegistry
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject

/**
 * Client of the end-to-end bench (`e2e/bench.mts`), which runs a real Kimi Code
 * server on the host whose model is a scripted fake. Tests script the model's
 * replies to their own prompt (matched by a unique marker in its text) before
 * driving the app, and set up starting state (sessions, history) through it.
 *
 * The emulator reaches the host's loopback at 10.0.2.2; the instrumentation
 * argument `benchUrl` overrides the control address.
 */
object Bench {
    private val controlUrl: String =
        InstrumentationRegistry.getArguments().getString("benchUrl") ?: "http://10.0.2.2:58741"

    data class Info(val serverUrl: String, val token: String, val workspace: String, val serverVersion: String)

    val info: Info by lazy {
        val o = JSONObject(call("GET", "/bench"))
        Info(o.getString("serverUrl"), o.getString("token"), o.getString("workspace"), o.getString("serverVersion"))
    }

    /** The model answers the prompt containing [match] with [steps], one step per model request. */
    fun script(match: String, vararg steps: JSONObject) {
        call("POST", "/script", JSONObject().put("match", match).put("steps", JSONArray(steps.toList())))
    }

    /**
     * Creates a session in [cwd] (default: the bench workspace) and runs each of
     * [prompts] to the end of its turn. Returns the session id.
     */
    fun createSession(
        title: String? = null,
        cwd: String? = null,
        prompts: List<String> = emptyList(),
        /** The session's permission mode on the wire (`manual`, `yolo`, `auto`); the server default otherwise. */
        permissionMode: String? = null,
        /** Starts the session in plan mode: the agent plans, then asks to exit with the plan. */
        planMode: Boolean = false,
        /** Gives the session a new worktree made from this branch of the repository [cwd];
         * returns without waiting for its setup. */
        worktreeBranch: String? = null,
    ): String {
        val body = JSONObject().put("prompts", JSONArray(prompts))
        title?.let { body.put("title", it) }
        cwd?.let { body.put("cwd", it) }
        permissionMode?.let { body.put("permissionMode", it) }
        if (planMode) body.put("planMode", true)
        worktreeBranch?.let { body.put("worktreeBranch", it) }
        return JSONObject(call("POST", "/session", body)).getString("id")
    }

    /** Sends a prompt to [sessionId] as another client would, without waiting for its turn. */
    fun sendPrompt(sessionId: String, text: String) {
        call("POST", "/session/$sessionId/prompt", JSONObject().put("text", text))
    }

    /** Archives, restores, deletes or cancels the turn of [sessionId], as another client would. */
    fun sessionAction(sessionId: String, action: String) {
        call("POST", "/session/$sessionId/$action", JSONObject())
    }

    /** Renames [sessionId] as another client would. */
    fun renameSession(sessionId: String, title: String) {
        call("POST", "/session/$sessionId/title", JSONObject().put("title", title))
    }

    /** Compacts [sessionId] as another client would and returns once the compaction is
     * in its conversation. Script the summary as the next reply of the session's prompt. */
    fun compact(sessionId: String) {
        call("POST", "/session/$sessionId/compact", JSONObject())
    }

    /** The main agent's settings as another client opening [sessionId] reads them. */
    data class AgentSettings(val model: String?, val thinking: String?, val permissionMode: String?, val swarmMode: Boolean?)

    fun agentSettings(sessionId: String): AgentSettings {
        val o = JSONObject(call("GET", "/session/$sessionId/agent"))
        return AgentSettings(
            model = o.optString("model").takeIf { !o.isNull("model") },
            thinking = o.optString("thinking").takeIf { !o.isNull("thinking") },
            permissionMode = o.optString("permissionMode").takeIf { !o.isNull("permissionMode") },
            swarmMode = if (o.isNull("swarmMode")) null else o.getBoolean("swarmMode"),
        )
    }

    /** Blocks until [sessionId] waits for an approval; returns its interaction id. */
    fun awaitApproval(sessionId: String): String =
        JSONObject(call("GET", "/session/$sessionId/approval")).getString("interactionId")

    /** Answers the approval [sessionId] waits for (`approved` or `rejected`), as another client would. */
    fun answerApproval(sessionId: String, decision: String = "approved") {
        call("POST", "/session/$sessionId/approval", JSONObject().put("decision", decision))
    }

    /** Sets the server's default model to the alias [model] (`testkit`, `testkit-think`), as another client would. */
    fun setDefaultModel(model: String) {
        call("POST", "/config", JSONObject().put("defaultModel", model))
    }

    /** Restarts the server with the model aliases [removeModels] left out of its config,
     * as an admin editing `config.toml` would; none restores the full config. With
     * [sessionIndex] the server lists sessions from its session index, its default, whose
     * list can leave out a new workspace's session for up to a minute. Returns once the
     * server answers again; the app's connections drop meanwhile. */
    fun restartServer(removeModels: List<String> = emptyList(), sessionIndex: Boolean = false) {
        call(
            "POST",
            "/restart",
            JSONObject().put("removeModels", JSONArray(removeModels)).put("sessionIndex", sessionIndex),
        )
    }

    /** How many sessions of the workspace root [cwd] the server's session list holds now;
     * [grouped]: its grouped answer. */
    fun listedSessions(cwd: String, grouped: Boolean = false): Int =
        JSONObject(call("GET", "/listed?cwd=" + URLEncoder.encode(cwd, "UTF-8") + "&grouped=$grouped")).getInt("count")

    /** Makes sure the server holds at least [count] workspaces besides the scenarios' own,
     * each with a session; a second call adds none. */
    fun ensureWorkspaces(count: Int) {
        call("POST", "/workspaces", JSONObject().put("count", count))
    }

    /** Creates a directory on the server host (a new workspace) and returns its path. With
     * [git], a git repository on branch `main` holding one commit. With [holdCheckout] too,
     * every checkout in it, the server's worktree setup included, waits until
     * `createDirectory("<name>-go")`, for 120 s at most. With [failCheckout], every
     * checkout then fails, printing "bench: checkout refused", until
     * `createDirectory("<name>-fixed")`. */
    fun createDirectory(
        name: String,
        git: Boolean = false,
        holdCheckout: Boolean = false,
        failCheckout: Boolean = false,
    ): String =
        JSONObject(
            call(
                "POST",
                "/dir",
                JSONObject().put("name", name).put("git", git).put("holdCheckout", holdCheckout)
                    .put("failCheckout", failCheckout),
            ),
        ).getString("path")

    data class Worktree(val path: String, val branch: String)

    /** Blocks until the worktree setup of [sessionId] is ready. */
    fun readyWorktree(sessionId: String): Worktree {
        val o = JSONObject(call("GET", "/session/$sessionId/worktree"))
        return Worktree(o.getString("path"), o.getString("branch"))
    }

    data class WorktreeState(val directory: Boolean, val branch: Boolean)

    /** Whether [worktree]'s directory and its branch in the repository [repo] still exist. */
    fun worktreeState(repo: String, worktree: Worktree): WorktreeState {
        val query = listOf("repo" to repo, "path" to worktree.path, "branch" to worktree.branch)
            .joinToString("&") { (key, value) -> key + "=" + URLEncoder.encode(value, "UTF-8") }
        val o = JSONObject(call("GET", "/worktree?$query"))
        return WorktreeState(o.getBoolean("directory"), o.getBoolean("branch"))
    }

    /** How many requests of the app the bench has answered so far. */
    fun answeredCount(): Int = JSONObject(call("GET", "/answered?since=0")).getInt("total")

    /** The app's requests answered since the [since]-th, as "METHOD /path", in the order
     * their answers ended. */
    fun answeredSince(since: Int): List<String> {
        val array = JSONObject(call("GET", "/answered?since=$since")).getJSONArray("answered")
        return List(array.length()) { array.getString(it) }
    }

    /** From now on the app gets no answer to a [method] request whose path ends with
     * [path]: the server handles it, then the connection is cut. */
    fun dropAnswers(method: String, path: String) {
        call("POST", "/drop", JSONObject().put("method", method).put("path", path))
    }

    /** From now on a [method] request whose path ends with [path] never reaches the
     * server: its connection is cut. */
    fun refuseRequests(method: String, path: String) {
        call("POST", "/drop", JSONObject().put("method", method).put("path", path).put("refuse", true))
    }

    /** How many requests [dropAnswers] or [refuseRequests] cut so far. */
    fun droppedAnswers(): Int = JSONObject(call("GET", "/drop")).getInt("dropped")

    /** Ends [dropAnswers] or [refuseRequests]; returns how many requests were cut. */
    fun passAnswers(): Int = JSONObject(call("POST", "/drop/stop", JSONObject())).getInt("dropped")

    /** Blocks until the model has stopped at the hold point [name]. */
    fun awaitHold(name: String) {
        call("GET", "/hold/$name/reached")
    }

    fun releaseHold(name: String) {
        call("POST", "/hold/$name/release", JSONObject())
    }

    /** One model request, as the fake model received it. */
    data class Request(
        val state: String,
        val model: String?,
        /** The last tool result in the conversation (what a tool call returned). */
        val toolResult: String?,
        /** User texts since the model's last reply: the prompt, or steers. */
        val userTexts: List<String>,
        /** The request body without messages and tools (thinking, effort…). */
        val options: JSONObject,
        /** In plan mode, the plan file the server told the model to write. */
        val planFile: String?,
    )

    /** The model requests made for the prompt containing [match], oldest first. */
    fun requests(match: String): List<Request> {
        val array = JSONArray(call("GET", "/requests?match=" + URLEncoder.encode(match, "UTF-8")))
        return List(array.length()) { i ->
            val o = array.getJSONObject(i)
            val texts = o.getJSONArray("userTexts")
            Request(
                state = o.getString("state"),
                model = o.optString("model").takeIf { !o.isNull("model") },
                toolResult = o.optString("toolResult").takeIf { !o.isNull("toolResult") },
                userTexts = List(texts.length()) { texts.getString(it) },
                options = o.getJSONObject("options"),
                planFile = o.optString("planFile").takeIf { !o.isNull("planFile") },
            )
        }
    }

    /** The states (`finished`, `aborted`, `held`…) of the model requests made for the prompt containing [match]. */
    fun requestStates(match: String): List<String> = requests(match).map { it.state }

    private fun call(method: String, path: String, body: JSONObject? = null): String {
        val connection = URL(controlUrl + path).openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = 5_000
        connection.readTimeout = 60_000
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        val status = connection.responseCode
        val text = (if (status < 400) connection.inputStream else connection.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        check(status < 400) { "bench $method $path -> $status: $text" }
        return text
    }
}

/** Model replies for [Bench.script]; each is one answer to one model request. */
object Model {
    fun say(vararg chunks: String): JSONObject = JSONObject().put("say", JSONArray(chunks.toList()))

    fun think(thought: String, answer: String): JSONObject = JSONObject().put("think", thought).put("say", answer)

    fun bash(command: String): JSONObject = JSONObject().put("bash", command)

    /** A call of any tool, e.g. `call("Write", "path" to "/x", "content" to "y")`. */
    fun call(tool: String, vararg args: Pair<String, Any?>): JSONObject =
        JSONObject().put("call", tool).put("args", JSONObject(args.toMap()))

    /** Several parts (text, tool calls) in one model reply. */
    fun reply(vararg parts: JSONObject): JSONObject = JSONObject().put("reply", JSONArray(parts.toList()))

    /** [step], stopped after its first [after] units until [Bench.releaseHold] (or a client abort). */
    fun hold(name: String, after: Int, step: JSONObject): JSONObject =
        JSONObject().put("hold", name).put("after", after).put("step", step)

    fun httpError(status: Int): JSONObject = JSONObject().put("httpError", status)

    /** [step], reporting [input] prompt tokens and [output] completion tokens. */
    fun withUsage(input: Int, output: Int, step: JSONObject): JSONObject =
        JSONObject().put("usage", JSONObject().put("input", input).put("output", output)).put("step", step)
}
