package fr.louissaglio.kimi.android.data.network

import fr.louissaglio.kimi.android.data.DataError
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** Errors can come back as HTTP 200 with a non-zero [code]. [details] is only read on
 * the 40931 occupancy error. */
@Serializable
data class Envelope<T>(
    val code: Int = 0,
    val msg: String = "",
    val data: T? = null,
    val details: JsonObject? = null,
)

/** The empty-response message reaches the user verbatim. */
fun <T> Envelope<T>.toResult(): Result<T> = when {
    code != 0 -> Result.failure(DataError.Api(code, msg, details))
    data == null -> Result.failure(DataError.Api(code, "Unexpected empty server response"))
    else -> Result.success(data)
}

/** For endpoints whose success may carry no `data`; the caller says what null means. */
fun <T> Envelope<T>.toNullableResult(): Result<T?> = when {
    code != 0 -> Result.failure(DataError.Api(code, msg, details))
    else -> Result.success(data)
}

fun Envelope<*>.toAckResult(): Result<Unit> = when {
    code != 0 -> Result.failure(DataError.Api(code, msg, details))
    else -> Result.success(Unit)
}
