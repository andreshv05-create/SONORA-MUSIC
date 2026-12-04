package app.sonora.repository.jsoncatalog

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
import java.net.InetAddress
import org.json.JSONObject

/**
 * Catálogo en JSON Feed 1.1 (https://jsonfeed.org/version/1.1): cada canción es un elemento con un
 * adjunto de audio. Los datos musicales van en la extensión `_sonora` (ver la documentación 14).
 * Es solo datos: no hay scripts, ni cabeceras, ni reglas de extracción.
 */
class JsonFeedProvider : ProviderFactory {
    override val type = TYPE
    override val label = "Catálogo JSON (JSON Feed)"
    override val authMethods = listOf(AuthMethod.NONE)
    override val detectionOrder = 30

    override fun normalize(address: String, allowHttp: Boolean): String = UrlPolicy.document(address, allowHttp)

    override fun detect(url: String, http: HttpClient): Boolean =
        isFeed(parseObject(http.text(HttpRequest(url))))

    override fun create(config: SourceConfig, http: HttpClient): CatalogSource =
        JsonFeedSource(config.copy(url = normalize(config.url, config.allowHttp)), http)

    companion object {
        const val TYPE = "jsonfeed"

        internal fun isFeed(feed: JSONObject) = feed.optString("version").startsWith("https://jsonfeed.org/version/")
    }
}

class JsonFeedSource(
    private val config: SourceConfig,
    private val http: HttpClient,
    private val resolve: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() },
) : CatalogSource, ArtworkSource, StreamingSource, DownloadSource {

    // Evita resolver el mismo host miles de veces.
    private val hosts = HashMap<String, List<InetAddress>>()

    override fun connect(): SourceInfo {
        val feed = feed(config.url)
        return SourceInfo(
            name = feed.text("title", 80),
            description = feed.text("description", 300),
            owner = feed.optJSONArray("authors")?.optJSONObject(0)?.text("name", 80),
            imageUrl = feed.text("icon", 2000)?.let { safe(config.url, it) },
            version = "JSON Feed " + feed.optString("version").substringAfterLast('/'),
        )
    }

    override fun capabilities(): Set<Capability> = implemented()

    override fun catalog(page: String?): TrackPage {
        val address = page ?: config.url
        val feed = feed(address)
        val items = feed.optJSONArray("items") ?: throw SourceException(Problem.NOT_RECOGNIZED)
        val tracks = (0 until minOf(items.length(), MAX_ITEMS)).mapNotNull { index ->
            items.optJSONObject(index)?.let { track(address, it) }
        }
        val next = feed.text("next_url", 2000)?.let { safe(address, it) }?.takeIf { it != address }
        return TrackPage(tracks, next)
    }

    private fun track(page: String, item: JSONObject): RemoteTrack? {
        val id = item.text("id", 300) ?: return null
        val attachments = item.optJSONArray("attachments") ?: return null
        val audio = (0 until attachments.length())
            .mapNotNull { attachments.optJSONObject(it) }
            .firstOrNull { it.optString("mime_type").startsWith("audio/") } ?: return null
        // Una dirección no permitida descarta solo esa canción.
        val url = audio.text("url", 2000)?.let { safe(page, it) } ?: return null
        val extra = item.optJSONObject("_sonora") ?: JSONObject()
        val license = extra.text("license", 300)
        return RemoteTrack(
            id = id,
            title = item.text("title") ?: id,
            quality = AudioQuality(
                format = format(audio.optString("mime_type"), url),
                bitrateKbps = extra.positiveInt("bitrate_kbps"),
                sampleRate = extra.positiveInt("sample_rate"),
                bitDepth = extra.positiveInt("bit_depth"),
                sizeBytes = audio.positiveLong("size_in_bytes"),
            ),
            artist = extra.text("artist") ?: item.optJSONArray("authors")?.optJSONObject(0)?.text("name"),
            albumArtist = extra.text("album_artist"),
            album = extra.text("album"),
            albumId = extra.text("album"),
            trackNumber = extra.positiveInt("track"),
            discNumber = extra.positiveInt("disc"),
            year = extra.positiveInt("year"),
            genre = extra.text("genre") ?: item.optJSONArray("tags")?.optString(0)?.takeIf { it.isNotBlank() },
            durationMs = audio.positiveLong("duration_in_seconds")?.times(1000),
            artworkRef = item.text("image", 2000)?.let { safe(page, it) },
            locator = url,
            license = license,
            // Descargar exige permiso explícito del publicador y una licencia declarada.
            downloadable = extra.optBoolean("download") && license != null,
        )
    }

    private fun format(mime: String, url: String): String {
        val extension = url.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "").lowercase()
        if (extension in setOf("flac", "wav", "mp3", "m4a", "aac", "opus", "ogg")) return extension
        return when (mime.substringAfter('/').substringBefore(';')) {
            "mpeg" -> "mp3"
            "mp4" -> "m4a"
            "x-flac" -> "flac"
            "x-wav" -> "wav"
            else -> mime.substringAfter('/').substringBefore(';').take(8)
        }
    }

    override fun artwork(ref: String): ByteArray =
        http.image(HttpRequest(checked(config.url, ref))) { from, to -> checked(from, to) }

    override fun stream(track: TrackRef) =
        MediaRequest(checked(config.url, track.locator ?: throw SourceException(Problem.NOT_RECOGNIZED)))

    override fun download(track: TrackRef) = stream(track)

    private fun feed(address: String): JSONObject {
        val feed = parseObject(http.text(HttpRequest(address)) { from, to -> checked(from, to) })
        if (!JsonFeedProvider.isFeed(feed)) throw SourceException(Problem.NOT_RECOGNIZED)
        return feed
    }

    private fun checked(parent: String, reference: String): String =
        UrlPolicy.child(parent, reference, config.allowHttp) { host -> hosts.getOrPut(host) { resolve(host) } }

    private fun safe(parent: String, reference: String): String? = try {
        checked(parent, reference)
    } catch (e: SourceException) {
        null
    }

    private companion object {
        const val MAX_ITEMS = 5_000
    }
}
