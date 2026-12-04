package app.sonora.repository.jsoncatalog

import app.sonora.repository.api.ArtworkSource
import app.sonora.repository.api.AudioQuality
import app.sonora.repository.api.AuthMethod
import app.sonora.repository.api.Capability
import app.sonora.repository.api.CatalogSource
import app.sonora.repository.api.DocumentContext
import app.sonora.repository.api.Documents
import app.sonora.repository.api.DownloadSource
import app.sonora.repository.api.Probe
import app.sonora.repository.api.Resolver
import app.sonora.repository.api.systemResolver
import app.sonora.repository.api.HttpClient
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
import org.json.JSONObject

/**
 * Catálogo en JSON Feed 1.1 (https://jsonfeed.org/version/1.1): cada canción es un elemento con un
 * adjunto de audio. Los datos musicales van en la extensión `_sonora` (ver la documentación 14).
 * Es solo datos: no hay scripts, ni cabeceras, ni reglas de extracción.
 */
class JsonFeedProvider : ProviderFactory {
    override val type = TYPE
    override val label = "Catálogo JSON (JSON Feed)"
    override val authMethods = listOf(AuthMethod.NONE, AuthMethod.PASSWORD, AuthMethod.API_KEY)
    override val detectionOrder = 2
    override val isDocument = true

    override fun normalize(address: String, allowHttp: Boolean): String = UrlPolicy.document(address, allowHttp)

    override fun recognizes(document: Probe): Boolean = isFeed(parseObject(document.text))

    override fun create(config: SourceConfig, http: HttpClient): CatalogSource =
        JsonFeedSource(config.copy(url = normalize(config.url, config.allowHttp)), http)

    companion object {
        const val TYPE = "jsonfeed"

        internal fun isFeed(feed: JSONObject) = feed.optString("version").startsWith("https://jsonfeed.org/version/")
    }
}

class JsonFeedSource(
    config: SourceConfig,
    http: HttpClient,
    resolve: Resolver = systemResolver,
) : DocumentContext(config, http, resolve), CatalogSource, ArtworkSource, StreamingSource, DownloadSource {

    override fun connect(): SourceInfo {
        val (base, feed) = feed(config.url)
        return SourceInfo(
            name = feed.text("title", 80),
            description = feed.text("description", 300),
            owner = feed.optJSONArray("authors")?.optJSONObject(0)?.text("name", 80),
            imageUrl = safe(base, feed.text("icon", 2000)),
            version = "JSON Feed " + feed.optString("version").substringAfterLast('/'),
        )
    }

    override fun capabilities(): Set<Capability> = implemented()

    override fun catalog(page: String?): TrackPage {
        val (address, feed) = feed(page ?: config.url)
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
                format = Documents.audioFormat(audio.optString("mime_type"), url),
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
            artworkRef = safe(page, item.text("image", 2000)),
            locator = url,
            license = license,
            // Descargar exige permiso explícito del publicador y una licencia declarada.
            downloadable = extra.optBoolean("download") && license != null,
        )
    }

    override fun artwork(ref: String): ByteArray = picture(ref)

    override fun stream(track: TrackRef) = media(track.locator)

    override fun download(track: TrackRef) = stream(track)

    /** Devuelve la dirección final (base de las rutas relativas) y el feed. */
    private fun feed(address: String): Pair<String, JSONObject> {
        val probe = document(address)
        val feed = parseObject(probe.text)
        if (!JsonFeedProvider.isFeed(feed)) throw SourceException(Problem.NOT_RECOGNIZED)
        return probe.url to feed
    }

    private companion object {
        const val MAX_ITEMS = 5_000
    }
}
