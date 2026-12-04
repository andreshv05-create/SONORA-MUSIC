package app.sonora.repository.jellyfin

import app.sonora.repository.api.ArtworkSource
import app.sonora.repository.api.AudioQuality
import app.sonora.repository.api.AuthMethod
import app.sonora.repository.api.Capability
import app.sonora.repository.api.CatalogSource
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
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONObject

/** API de Jellyfin con la cabecera `Authorization: MediaBrowser` (las formas antiguas están obsoletas). */
class JellyfinProvider : ProviderFactory {
    override val type = TYPE
    override val label = "Jellyfin"
    override val authMethods = listOf(AuthMethod.PASSWORD, AuthMethod.API_KEY)
    override val detectionOrder = 10

    override fun normalize(address: String, allowHttp: Boolean): String = UrlPolicy.server(address, allowHttp)

    override fun detect(url: String, http: HttpClient): Boolean =
        parseObject(http.text(HttpRequest("$url/System/Info/Public"))).optString("ProductName").startsWith("Jellyfin")

    override fun create(config: SourceConfig, http: HttpClient): CatalogSource =
        JellyfinSource(config.copy(url = normalize(config.url, config.allowHttp)), http)

    companion object {
        const val TYPE = "jellyfin"
    }
}

class JellyfinSource(private val config: SourceConfig, private val http: HttpClient) :
    SearchableSource, ArtworkSource, StreamingSource, DownloadSource {

    private data class Session(val token: String, val userId: String?, val canDownload: Boolean)

    // Se comparte entre la interfaz y el reproductor para no abrir una sesión por canción.
    private val key = listOf(config.url, config.username, config.secret.hashCode(), config.auth, config.deviceId).joinToString("|")

    override fun connect(): SourceInfo {
        sessions.remove(key)
        session()
        val info = parseObject(get("/System/Info"))
        return SourceInfo(name = info.text("ServerName", 80), version = info.text("Version")?.let { "Jellyfin $it" })
    }

    override fun capabilities(): Set<Capability> =
        if (session().canDownload) implemented() else implemented() - Capability.DOWNLOAD

    override fun catalog(page: String?): TrackPage {
        val start = page?.toIntOrNull() ?: 0
        val result = items("StartIndex=$start&Limit=$PAGE&SortBy=SortName")
        val tracks = tracks(result)
        val next = start + (result.optJSONArray("Items")?.length() ?: 0)
        return TrackPage(tracks, if (next > start && next < result.optInt("TotalRecordCount")) next.toString() else null)
    }

    override fun search(query: String, limit: Int): List<RemoteTrack> =
        tracks(items("Limit=$limit&searchTerm=" + URLEncoder.encode(query, "UTF-8")))

    private fun items(parameters: String): JSONObject {
        val user = session().userId?.let { "&userId=" + encode(it) }.orEmpty()
        return parseObject(get("/Items?IncludeItemTypes=Audio&Recursive=true&Fields=MediaSources,Genres$user&$parameters"))
    }

    private fun tracks(result: JSONObject): List<RemoteTrack> {
        val items = result.optJSONArray("Items") ?: return emptyList()
        val downloadable = session().canDownload
        return (0 until items.length()).mapNotNull { index ->
            val item = items.optJSONObject(index) ?: return@mapNotNull null
            val id = item.text("Id") ?: return@mapNotNull null
            val media = item.optJSONArray("MediaSources")?.optJSONObject(0)
            val streams = media?.optJSONArray("MediaStreams")
            val audio = (0 until (streams?.length() ?: 0))
                .mapNotNull { streams!!.optJSONObject(it) }
                .firstOrNull { it.optString("Type") == "Audio" }
            val albumId = item.text("AlbumId")
            RemoteTrack(
                id = id,
                title = item.text("Name") ?: id,
                quality = AudioQuality(
                    format = format(media),
                    bitrateKbps = media?.positiveInt("Bitrate")?.div(1000),
                    sampleRate = audio?.positiveInt("SampleRate"),
                    bitDepth = audio?.positiveInt("BitDepth"),
                    sizeBytes = media?.positiveLong("Size"),
                ),
                artist = item.optJSONArray("Artists")?.optString(0)?.takeIf { it.isNotBlank() },
                albumArtist = item.text("AlbumArtist"),
                album = item.text("Album"),
                albumId = albumId,
                trackNumber = item.positiveInt("IndexNumber"),
                discNumber = item.positiveInt("ParentIndexNumber"),
                year = item.positiveInt("ProductionYear"),
                genre = item.optJSONArray("Genres")?.optString(0)?.takeIf { it.isNotBlank() },
                // 1 tick = 100 nanosegundos.
                durationMs = item.positiveLong("RunTimeTicks")?.div(10_000),
                artworkRef = when {
                    item.optJSONObject("ImageTags")?.has("Primary") == true -> id
                    item.text("AlbumPrimaryImageTag") != null -> albumId
                    else -> null
                },
                downloadable = downloadable,
            )
        }
    }

    // La extensión del archivo es más precisa que el contenedor ("mov,mp4,m4a,...").
    private fun format(media: JSONObject?): String {
        val extension = media?.text("Path", 2000)?.substringAfterLast('.', "").orEmpty().lowercase()
        if (extension.length in 2..5) return extension
        return media?.text("Container", 40).orEmpty().substringBefore(',').lowercase()
    }

    override fun artwork(ref: String): ByteArray = authorized { token ->
        http.image(HttpRequest("${config.url}/Items/${encode(ref)}/Images/Primary?maxWidth=600", headers = headers(token)))
    }

    override fun stream(track: TrackRef) =
        MediaRequest("${config.url}/Audio/${encode(track.id)}/stream?static=true", headers(session().token))

    override fun download(track: TrackRef): MediaRequest {
        if (!session().canDownload) throw SourceException(Problem.FORBIDDEN)
        return MediaRequest("${config.url}/Items/${encode(track.id)}/Download", headers(session().token))
    }

    private fun get(path: String): String = authorized { token ->
        http.text(HttpRequest(config.url + path, headers = headers(token)))
    }

    /** Si la sesión caducó, abre otra una sola vez. */
    private fun <T> authorized(block: (String) -> T): T = try {
        block(session().token)
    } catch (e: SourceException) {
        if (e.problem != Problem.WRONG_CREDENTIALS || config.auth != AuthMethod.PASSWORD) throw e
        sessions.remove(key)
        block(session().token)
    }

    private fun session(): Session = sessions[key] ?: synchronized(sessions) {
        sessions[key] ?: open().also { sessions[key] = it }
    }

    private fun open(): Session = when (config.auth) {
        // Una clave API no representa a un usuario: no hay política de descarga que consultar.
        AuthMethod.API_KEY -> Session(config.secret, null, canDownload = false).also {
            http.text(HttpRequest("${config.url}/System/Info", headers = headers(config.secret)))
        }
        AuthMethod.PASSWORD -> {
            val body = JSONObject().put("Username", config.username).put("Pw", config.secret).toString()
            val response = parseObject(
                http.text(
                    HttpRequest(
                        "${config.url}/Users/AuthenticateByName",
                        method = "POST",
                        headers = headers(null) + ("Content-Type" to "application/json"),
                        body = body.toByteArray(),
                    ),
                ),
            )
            val user = response.optJSONObject("User")
            Session(
                response.text("AccessToken") ?: throw SourceException(Problem.NOT_RECOGNIZED),
                user?.text("Id"),
                user?.optJSONObject("Policy")?.optBoolean("EnableContentDownloading") == true,
            )
        }
        AuthMethod.NONE -> throw SourceException(Problem.AUTH_NOT_SUPPORTED)
    }

    private fun headers(token: String?): Map<String, String> {
        var value = "MediaBrowser Client=\"SONORA\", Device=\"Android\", DeviceId=\"${clean(config.deviceId)}\", Version=\"1\""
        if (token != null) value += ", Token=\"${clean(token)}\""
        return mapOf("Authorization" to value)
    }

    // Evita que un valor rompa la cabecera.
    private fun clean(value: String) = value.filter { it != '"' && it != '\r' && it != '\n' }

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")

    private companion object {
        const val PAGE = 500
        val sessions = ConcurrentHashMap<String, Session>()
    }
}
