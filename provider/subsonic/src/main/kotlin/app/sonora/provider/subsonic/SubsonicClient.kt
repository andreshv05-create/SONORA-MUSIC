package app.sonora.provider.subsonic

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import javax.net.ssl.SSLException
import org.json.JSONException
import org.json.JSONObject

enum class AuthType { PASSWORD, API_KEY }

enum class Problem {
    BAD_ADDRESS, HTTP_NOT_ALLOWED, UNREACHABLE, CERTIFICATE, REDIRECT, NOT_SUBSONIC,
    WRONG_CREDENTIALS, AUTH_NOT_SUPPORTED, FORBIDDEN, SERVER_ERROR, SECRET_MISSING,
}

class SubsonicException(val problem: Problem) : IOException(problem.name)

data class RemoteSong(
    val id: String,
    val title: String,
    val artist: String?,
    val albumArtist: String?,
    val album: String?,
    val albumId: String?,
    val track: Int?,
    val disc: Int?,
    val year: Int?,
    val genre: String?,
    val durationSeconds: Int?,
    val sizeBytes: Long,
    val suffix: String,
    val coverArt: String?,
    val sampleRate: Int?,
    val bitDepth: Int?,
)

/**
 * Cliente de la API Subsonic / OpenSubsonic (https://opensubsonic.netlify.app/docs/).
 * Nunca incluye direcciones con credenciales en los mensajes de error.
 */
class SubsonicClient(
    address: String,
    private val username: String,
    private val secret: String,
    private val auth: AuthType,
    allowHttp: Boolean,
) {
    private val base = normalizeAddress(address, allowHttp)

    fun ping() {
        call("ping")
    }

    /** Todas las canciones. OpenSubsonic pide que search3 con consulta vacía devuelva todo. */
    fun songs(): List<RemoteSong> {
        val found = LinkedHashMap<String, RemoteSong>()
        var offset = 0
        while (true) {
            val page = call(
                "search3",
                "query" to "", "artistCount" to "0", "albumCount" to "0",
                "songCount" to PAGE.toString(), "songOffset" to offset.toString(),
            ).optJSONObject("searchResult3").songs("song")
            val before = found.size
            page.forEach { found[it.id] = it }
            if (page.isEmpty() || found.size == before) break
            offset += page.size
        }
        // Servidores antiguos no devuelven nada con la consulta vacía.
        return if (found.isEmpty()) songsByAlbum() else found.values.toList()
    }

    fun songsByAlbum(): List<RemoteSong> {
        val found = LinkedHashMap<String, RemoteSong>()
        val albums = LinkedHashSet<String>()
        var offset = 0
        while (true) {
            val list = call(
                "getAlbumList2",
                "type" to "alphabeticalByName", "size" to PAGE.toString(), "offset" to offset.toString(),
            ).optJSONObject("albumList2")?.optJSONArray("album") ?: break
            val before = albums.size
            for (i in 0 until list.length()) albums.add(list.getJSONObject(i).getString("id"))
            if (albums.size == before) break
            offset += list.length()
        }
        for (id in albums) {
            call("getAlbum", "id" to id).optJSONObject("album").songs("song").forEach { found[it.id] = it }
        }
        return found.values.toList()
    }

    /** `format=raw` pide el archivo original, sin conversión. */
    fun streamUrl(songId: String): String = url("stream", "id" to songId, "format" to "raw")

    fun coverArt(id: String): ByteArray {
        val connection = open(url("getCoverArt", "id" to id, "size" to "600"))
        try {
            if (connection.contentType?.startsWith("image/") != true) throw SubsonicException(Problem.SERVER_ERROR)
            return connection.inputStream.use { it.readBytes() }
        } finally {
            connection.disconnect()
        }
    }

    internal fun url(endpoint: String, vararg parameters: Pair<String, String>): String {
        val all = mutableListOf("v" to API_VERSION, "c" to CLIENT, "f" to "json")
        when (auth) {
            AuthType.API_KEY -> all += "apiKey" to secret
            AuthType.PASSWORD -> {
                val salt = randomSalt()
                all += listOf("u" to username, "t" to token(secret, salt), "s" to salt)
            }
        }
        all += parameters
        return "$base/rest/$endpoint?" + all.joinToString("&") { (k, v) -> "$k=" + URLEncoder.encode(v, "UTF-8") }
    }

    private fun open(address: String): HttpURLConnection {
        try {
            val connection = URL(address).openConnection() as HttpURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            // No se siguen redirecciones para no enviar credenciales a otro sitio.
            connection.instanceFollowRedirects = false
            val status = connection.responseCode
            if (status in 300..399) throw SubsonicException(Problem.REDIRECT)
            if (status == 401 || status == 403) throw SubsonicException(Problem.WRONG_CREDENTIALS)
            if (status == 404) throw SubsonicException(Problem.NOT_SUBSONIC)
            if (status !in 200..299) throw SubsonicException(Problem.SERVER_ERROR)
            return connection
        } catch (e: SubsonicException) {
            throw e
        } catch (e: SSLException) {
            throw SubsonicException(Problem.CERTIFICATE)
        } catch (e: IOException) {
            throw SubsonicException(Problem.UNREACHABLE)
        } catch (e: IllegalArgumentException) {
            throw SubsonicException(Problem.BAD_ADDRESS)
        }
    }

    private fun call(endpoint: String, vararg parameters: Pair<String, String>): JSONObject {
        val connection = open(url(endpoint, *parameters))
        val text = try {
            connection.inputStream.use { it.readBytes().decodeToString() }
        } catch (e: IOException) {
            throw SubsonicException(Problem.UNREACHABLE)
        } finally {
            connection.disconnect()
        }
        return parseResponse(text)
    }

    companion object {
        private const val API_VERSION = "1.16.1"
        private const val CLIENT = "sonora"
        private const val PAGE = 500

        fun normalizeAddress(input: String, allowHttp: Boolean): String {
            var text = input.trim()
            if (text.isEmpty()) throw SubsonicException(Problem.BAD_ADDRESS)
            if (!text.contains("://")) text = "https://$text"
            val uri = runCatching { URI(text) }.getOrNull() ?: throw SubsonicException(Problem.BAD_ADDRESS)
            val scheme = uri.scheme?.lowercase()
            if (scheme != "https" && scheme != "http") throw SubsonicException(Problem.BAD_ADDRESS)
            if (uri.host == null || uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) {
                throw SubsonicException(Problem.BAD_ADDRESS)
            }
            if (scheme == "http" && !allowHttp) throw SubsonicException(Problem.HTTP_NOT_ALLOWED)
            val port = if (uri.port >= 0) ":${uri.port}" else ""
            val path = uri.rawPath.orEmpty().trimEnd('/').removeSuffix("/rest")
            return "$scheme://${uri.host}$port$path"
        }

        fun token(password: String, salt: String): String =
            MessageDigest.getInstance("MD5").digest((password + salt).toByteArray())
                .joinToString("") { "%02x".format(it) }

        private fun randomSalt(): String {
            val bytes = ByteArray(8)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        internal fun parseResponse(text: String): JSONObject {
            val response = try {
                JSONObject(text).getJSONObject("subsonic-response")
            } catch (e: JSONException) {
                throw SubsonicException(Problem.NOT_SUBSONIC)
            }
            if (response.optString("status") == "ok") return response
            throw SubsonicException(
                when (response.optJSONObject("error")?.optInt("code")) {
                    40, 44 -> Problem.WRONG_CREDENTIALS
                    41, 42, 43 -> Problem.AUTH_NOT_SUPPORTED
                    50 -> Problem.FORBIDDEN
                    else -> Problem.SERVER_ERROR
                },
            )
        }

        internal fun JSONObject?.songs(key: String): List<RemoteSong> {
            val array = this?.optJSONArray(key) ?: return emptyList()
            return (0 until array.length()).mapNotNull { index ->
                val song = array.getJSONObject(index)
                val id = song.text("id") ?: return@mapNotNull null
                if (song.optBoolean("isDir") || song.optBoolean("isVideo")) return@mapNotNull null
                RemoteSong(
                    id = id,
                    title = song.text("title") ?: id,
                    artist = song.text("artist"),
                    albumArtist = song.text("displayAlbumArtist"),
                    album = song.text("album"),
                    albumId = song.text("albumId"),
                    track = song.number("track"),
                    disc = song.number("discNumber"),
                    year = song.number("year"),
                    genre = song.text("genre"),
                    durationSeconds = song.number("duration"),
                    sizeBytes = song.optLong("size", 0),
                    suffix = song.text("suffix").orEmpty().lowercase(),
                    coverArt = song.text("coverArt"),
                    sampleRate = song.number("samplingRate"),
                    bitDepth = song.number("bitDepth"),
                )
            }
        }

        private fun JSONObject.text(key: String): String? =
            if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

        private fun JSONObject.number(key: String): Int? = optInt(key, 0).takeIf { it > 0 }
    }
}
