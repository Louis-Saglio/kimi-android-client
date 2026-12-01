package fr.louissaglio.kimi.android.e2e

import androidx.test.platform.app.InstrumentationRegistry
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

/**
 * Client of the end-to-end bench (`e2e/bench.mts`), which runs a real Kimi Code
 * server on the host whose model is a scripted fake. Tests script the model's
 * replies to their own prompt (matched by a unique marker in its text) before
 * driving the app.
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

    /** Blocks until the model has stopped at the hold point [name]. */
    fun awaitHold(name: String) {
        call("GET", "/hold/$name/reached")
    }

    fun releaseHold(name: String) {
        call("POST", "/hold/$name/release", JSONObject())
    }

    /** The states (`finished`, `aborted`, `held`…) of the model requests made for the prompt containing [match]. */
    fun requestStates(match: String): List<String> {
        val array = JSONArray(call("GET", "/requests?match=$match"))
        return List(array.length()) { array.getJSONObject(it).getString("state") }
    }

    private fun call(method: String, path: String, body: JSONObject? = null): String {
        val connection = URL(controlUrl + path).openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = 5_000
        connection.readTimeout = 30_000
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

    fun bash(command: String): JSONObject = JSONObject().put("bash", command)

    /** [step], stopped after its first [after] units until [Bench.releaseHold] (or a client abort). */
    fun hold(name: String, after: Int, step: JSONObject): JSONObject =
        JSONObject().put("hold", name).put("after", after).put("step", step)
}
