package app.sonora.repository.api

import org.json.JSONException
import org.json.JSONObject

/** Lectura tolerante de JSON ajeno. */
fun parseObject(text: String): JSONObject = try {
    JSONObject(text)
} catch (e: JSONException) {
    throw SourceException(Problem.NOT_RECOGNIZED)
}

fun JSONObject.text(key: String, max: Int = 500): String? =
    if (isNull(key)) null else optString(key).trim().take(max).takeIf { it.isNotEmpty() }

fun JSONObject.positiveInt(key: String): Int? = optInt(key, 0).takeIf { it > 0 }

fun JSONObject.positiveLong(key: String): Long? = optLong(key, 0).takeIf { it > 0 }
