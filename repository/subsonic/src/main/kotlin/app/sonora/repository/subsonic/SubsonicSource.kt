package app.sonora.repository.subsonic

import app.sonora.repository.api.ArtworkSource
import app.sonora.repository.api.AudioQuality
import app.sonora.repository.api.AuthMethod
import app.sonora.repository.api.Capability
import app.sonora.repository.api.CatalogSource
import app.sonora.repository.api.ChangeAwareSource
import app.sonora.repository.api.DownloadSource
import app.sonora.repository.api.HttpClient
import app.sonora.repository.api.HttpRequest
import app.sonora.repository.api.MediaRequest
import app.sonora.repository.api.Problem
import app.sonora.repository.api.ProviderFactory
import app.sonora.repository.api.RemoteTrack
import app.sonora.repository.api.SearchableSource
import app.sonora.repository.api.SourceConfig
import app.sonora.repository.api.SourceException
import app.sonora.repository.api.SourceInfo
import app.sonora.repository.api.StreamingSource
import app.sonora.repository.api.TrackPage
import app.sonora.repository.api.TrackRef
import app.sonora.repository.api.UrlPolicy
import app.sonora.repository.api.implemented
import app.sonora.repository.api.parseObject
import app.sonora.repository.api.positiveInt
import app.sonora.repository.api.positiveLong
import app.sonora.repository.api.text
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import org.json.JSONObject

/** Subsonic y OpenSubsonic (https://opensubsonic.netlify.app/docs/). Sirve para Navidrome, entre otros. */
class SubsonicProvider : ProviderFactory {
    override val type = TYPE
    override val label = "Subsonic / OpenSubsonic (Navidrome)"
    override val authMethods = listOf(AuthMethod.PASSWORD, AuthMethod.API_KEY)
    override val detectionOrder = 20

    override fun normalize(address: String, allowHttp: Boolean): String =
        UrlPolicy.server(address, allowHttp).removeSuffix("/rest")

    // Sin credenciales el servidor contesta un error, pero con el sobre propio de Subsonic.
    override fun detect(url: String, http: HttpClient): Boolean =
        parseObject(http.text(HttpRequest("$url/rest/ping?f=json&v=1.16.1&c=sonora"))).has("subsonic-response")

    override fun create(config: SourceConfig, http: HttpClient): CatalogSource =
        SubsonicSource(config.copy(url = normalize(config.url, config.allowHttp)), http)

    companion object {
        const val TYPE = "subsonic"
    }
}

class SubsonicSource(private val config: SourceConfig, private val http: HttpClient) :
    SearchableSource, ArtworkSource, StreamingSource, DownloadSource, ChangeAwareSource {

    private var canDownload: Boolean? = null

    override fun connect(): SourceInfo {
        val response = call("ping")
        canDownload = downloadAllowed()
        val product = response.text("type")
        return SourceInfo(version = listOfNotNull(product, response.text("serverVersion")).joinToString(" ").ifEmpty { null })
    }

    override fun capabilities(): Set<Capability> {
        val allowed = canDownload ?: downloadAllowed().also { canDownload = it }
        return if (allowed) implemented() else implemented() - Capability.DOWNLOAD
    }

    // Con clave API no hay nombre de usuario que consultar: no se ofrece descargar.
    private fun downloadAllowed(): Boolean = config.auth == AuthMethod.PASSWORD && try {
        call("getUser", "username" to config.username).optJSONObject("user")?.optBoolean("downloadRole") == true
    } catch (e: SourceException) {
        false
    }

    /** OpenSubsonic pide que search3 con consulta vacía devuelva todo, por páginas. */
    override fun catalog(page: String?): TrackPage {
        val offset = page?.toIntOrNull() ?: 0
        val songs = songSearch("", PAGE, offset)
        // Servidores antiguos no devuelven nada con la consulta vacía.
        if (songs.isEmpty() && offset == 0) return TrackPage(byAlbum())
        return TrackPage(songs, if (songs.isEmpty()) null else (offset + songs.size).toString())
    }

    override fun search(query: String, limit: Int): List<RemoteTrack> = songSearch(query, limit, 0)

    private fun songSearch(query: String, count: Int, offset: Int): List<RemoteTrack> {
        val result = call(
            "search3",
            "query" to query, "artistCount" to "0", "albumCount" to "0",
            "songCount" to count.toString(), "songOffset" to offset.toString(),
        ).optJSONObject("searchResult3")
        return tracks(result, "song")
    }

    internal fun byAlbum(): List<RemoteTrack> {
        val albums = LinkedHashSet<String>()
        var offset = 0
        while (albums.size < MAX_ALBUMS) {
            val list = call(
                "getAlbumList2",
                "type" to "alphabeticalByName", "size" to PAGE.toString(), "offset" to offset.toString(),
            ).optJSONObject("albumList2")?.optJSONArray("album") ?: break
            val before = albums.size
            for (i in 0 until list.length()) list.optJSONObject(i)?.text("id")?.let(albums::add)
            if (albums.size == before) break
            offset += list.length()
        }
        val found = LinkedHashMap<String, RemoteTrack>()
        for (id in albums) {
            tracks(call("getAlbum", "id" to id).optJSONObject("album"), "song").forEach { found[it.id] = it }
        }
        return found.values.toList()
    }

    private fun tracks(parent: JSONObject?, key: String): List<RemoteTrack> {
        val array = parent?.optJSONArray(key) ?: return emptyList()
        val downloadable = Capability.DOWNLOAD in capabilities()
        return (0 until array.length()).mapNotNull { index ->
            val song = array.optJSONObject(index) ?: return@mapNotNull null
            val id = song.text("id") ?: return@mapNotNull null
            if (song.optBoolean("isDir") || song.optBoolean("isVideo")) return@mapNotNull null
            RemoteTrack(
                id = id,
                title = song.text("title") ?: id,
                quality = AudioQuality(
                    format = song.text("suffix", 8).orEmpty().lowercase(),
                    bitrateKbps = song.positiveInt("bitRate"),
                    sampleRate = song.positiveInt("samplingRate"),
                    bitDepth = song.positiveInt("bitDepth"),
                    sizeBytes = song.positiveLong("size"),
                ),
                artist = song.text("artist"),
                albumArtist = song.text("displayAlbumArtist"),
                album = song.text("album"),
                albumId = song.text("albumId"),
                trackNumber = song.positiveInt("track"),
                discNumber = song.positiveInt("discNumber"),
                year = song.positiveInt("year"),
                genre = song.text("genre"),
                durationMs = song.positiveLong("duration")?.times(1000),
                artworkRef = song.text("coverArt"),
                downloadable = downloadable,
            )
        }
    }

    override fun artwork(ref: String): ByteArray = http.image(HttpRequest(url("getCoverArt", "id" to ref, "size" to "600")))

    /** `format=raw` pide el archivo original, sin conversión. */
    override fun stream(track: TrackRef) = MediaRequest(url("stream", "id" to track.id, "format" to "raw"))

    override fun download(track: TrackRef): MediaRequest {
        if (Capability.DOWNLOAD !in capabilities()) throw SourceException(Problem.FORBIDDEN)
        return MediaRequest(url("download", "id" to track.id))
    }

    // lastScan no es parte de todas las implementaciones: sin él no se declara revisión.
    override fun revision(): String? {
        val status = call("getScanStatus").optJSONObject("scanStatus") ?: return null
        if (status.optBoolean("scanning")) return null
        val last = status.text("lastScan") ?: return null
        return "$last/${status.optLong("count")}"
    }

    internal fun url(endpoint: String, vararg parameters: Pair<String, String>): String {
        val all = mutableListOf("v" to "1.16.1", "c" to "sonora", "f" to "json")
        when (config.auth) {
            AuthMethod.API_KEY -> all += "apiKey" to config.secret
            AuthMethod.PASSWORD -> {
                val salt = randomSalt()
                all += listOf("u" to config.username, "t" to token(config.secret, salt), "s" to salt)
            }
            AuthMethod.NONE -> throw SourceException(Problem.AUTH_NOT_SUPPORTED)
        }
        all += parameters
        return "${config.url}/rest/$endpoint?" + all.joinToString("&") { (k, v) -> "$k=" + URLEncoder.encode(v, "UTF-8") }
    }

    private fun call(endpoint: String, vararg parameters: Pair<String, String>): JSONObject =
        parseResponse(http.text(HttpRequest(url(endpoint, *parameters))))

    companion object {
        private const val PAGE = 500
        private const val MAX_ALBUMS = 5_000

        fun token(password: String, salt: String): String =
            MessageDigest.getInstance("MD5").digest((password + salt).toByteArray())
                .joinToString("") { "%02x".format(it) }

        private fun randomSalt(): String {
            val bytes = ByteArray(8)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        internal fun parseResponse(text: String): JSONObject {
            val response = parseObject(text).optJSONObject("subsonic-response")
                ?: throw SourceException(Problem.NOT_RECOGNIZED)
            if (response.optString("status") == "ok") return response
            throw SourceException(
                when (response.optJSONObject("error")?.optInt("code")) {
                    40, 44 -> Problem.WRONG_CREDENTIALS
                    41, 42, 43 -> Problem.AUTH_NOT_SUPPORTED
                    50 -> Problem.FORBIDDEN
                    else -> Problem.SERVER_ERROR
                },
            )
        }
    }
}
