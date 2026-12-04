package app.sonora.repository.declarative

import app.sonora.repository.api.ArtworkSource
import app.sonora.repository.api.AudioQuality
import app.sonora.repository.api.AuthMethod
import app.sonora.repository.api.Capability
import app.sonora.repository.api.CatalogSource
import app.sonora.repository.api.DocumentContext
import app.sonora.repository.api.Documents
import app.sonora.repository.api.DownloadSource
import app.sonora.repository.api.HttpClient
import app.sonora.repository.api.Probe
import app.sonora.repository.api.Problem
import app.sonora.repository.api.ProviderFactory
import app.sonora.repository.api.RemoteTrack
import app.sonora.repository.api.Resolver
import app.sonora.repository.api.SourceConfig
import app.sonora.repository.api.SourceException
import app.sonora.repository.api.SourceInfo
import app.sonora.repository.api.StreamingSource
import app.sonora.repository.api.TrackPage
import app.sonora.repository.api.TrackRef
import app.sonora.repository.api.UrlPolicy
import app.sonora.repository.api.implemented
import app.sonora.repository.api.parseObject
import app.sonora.repository.api.text
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URLDecoder

/**
 * Manifiesto SONORA: un servidor propio describe **con datos** cómo leer su API REST
 * (dónde está la lista y cómo se llama cada campo). No admite código, métodos distintos de GET,
 * cabeceras propias ni consultas a otro servidor. Formato en la documentación 14.
 */
class ManifestProvider : ProviderFactory {
    override val type = "manifest"
    override val label = "API REST con manifiesto"
    override val authMethods = listOf(AuthMethod.NONE, AuthMethod.PASSWORD, AuthMethod.API_KEY)
    override val detectionOrder = 1
    override val isDocument = true

    override fun recognizes(document: Probe): Boolean = parseObject(document.text).has("sonora_manifest")

    override fun normalize(address: String, allowHttp: Boolean): String = UrlPolicy.document(address, allowHttp)

    override fun create(config: SourceConfig, http: HttpClient): CatalogSource =
        ManifestSource(config.copy(url = normalize(config.url, config.allowHttp)), http)
}

internal class Manifest(
    val base: String,
    val info: SourceInfo,
    val auth: String,
    val catalog: String,
    val items: String,
    val next: String?,
    val fields: Map<String, String>,
)

open class ManifestSource(
    config: SourceConfig,
    http: HttpClient,
    resolve: Resolver = http.resolve,
) : DocumentContext(config, http, resolve), CatalogSource, ArtworkSource, StreamingSource, DownloadSource {

    private var cached: Manifest? = null

    override fun connect(): SourceInfo {
        cached = null
        val manifest = manifest()
        return manifest.info.copy(imageUrl = safe(manifest.base, manifest.info.imageUrl))
    }

    override fun capabilities(): Set<Capability> =
        if ("download" in manifest().fields) implemented() else implemented() - Capability.DOWNLOAD

    private fun manifest(): Manifest = cached ?: read().also { cached = it }

    internal open fun read(): Manifest {
        val probe = document(config.url)
        val root = parseObject(probe.text)
        if (root.optInt("sonora_manifest") != 1) throw SourceException(Problem.NOT_RECOGNIZED)
        val catalog = root.optJSONObject("catalog") ?: throw SourceException(Problem.NOT_RECOGNIZED)
        val declared = catalog.optJSONObject("fields") ?: throw SourceException(Problem.NOT_RECOGNIZED)
        val fields = FIELDS.mapNotNull { name -> declared.text(name, 100)?.let { name to it } }.toMap()
        if ("id" !in fields || "title" !in fields || "url" !in fields) throw SourceException(Problem.NOT_RECOGNIZED)
        val auth = root.optJSONObject("auth")?.text("type", 10)?.lowercase() ?: "none"
        val method = when (auth) {
            "none" -> null
            "bearer" -> AuthMethod.API_KEY
            "basic" -> AuthMethod.PASSWORD
            else -> throw SourceException(Problem.AUTH_NOT_SUPPORTED)
        }
        if (method != null && config.auth != method) {
            throw SourceException(
                if (config.auth == AuthMethod.NONE) Problem.WRONG_CREDENTIALS else Problem.AUTH_NOT_SUPPORTED,
            )
        }
        return Manifest(
            base = probe.url,
            info = SourceInfo(
                name = root.text("name", 80),
                description = root.text("description", 300),
                owner = root.text("owner", 80),
                imageUrl = root.text("icon", 2000),
                version = root.text("version", 30),
                identifier = root.text("id", 100),
            ),
            auth = auth,
            catalog = endpoint(probe.url, catalog.text("url", 2000) ?: throw SourceException(Problem.NOT_RECOGNIZED)),
            items = catalog.text("items", 100).orEmpty(),
            next = catalog.text("next", 100),
            fields = fields,
        )
    }

    /** Las consultas de la API solo pueden ir al mismo servidor que publica el manifiesto. */
    private fun endpoint(base: String, reference: String): String {
        // El origen se compara antes de resolver nombres: otro servidor ni siquiera se consulta.
        val absolute = UrlPolicy.absolute(base, reference).toString()
        if (!UrlPolicy.sameOrigin(base, absolute)) throw SourceException(Problem.BLOCKED_ADDRESS)
        return checked(base, reference)
    }

    override fun catalog(page: String?): TrackPage {
        val manifest = manifest()
        val address = page ?: manifest.catalog
        val probe = document(address)
        val root = try {
            JSONTokener(probe.text).nextValue()
        } catch (e: JSONException) {
            throw SourceException(Problem.NOT_RECOGNIZED)
        }
        val items = lookup(root, manifest.items) as? JSONArray ?: throw SourceException(Problem.NOT_RECOGNIZED)
        val tracks = (0 until minOf(items.length(), MAX_ITEMS)).mapNotNull { index ->
            items.optJSONObject(index)?.let { track(manifest, probe.url, it) }
        }
        val next = manifest.next?.let { lookup(root, it) as? String }
            ?.takeIf { it.isNotBlank() }
            ?.let { endpoint(probe.url, it) }
            ?.takeIf { it != address }
        return TrackPage(tracks, next)
    }

    private fun track(manifest: Manifest, base: String, item: JSONObject): RemoteTrack? {
        fun raw(name: String): Any? = manifest.fields[name]?.let { lookup(item, it) }
        fun string(name: String, max: Int = 500): String? = when (val value = raw(name)) {
            is String -> value.trim().take(max).takeIf { it.isNotEmpty() }
            is Number -> value.toString()
            else -> null
        }
        fun number(name: String): Long? = (string(name)?.toDoubleOrNull())?.toLong()?.takeIf { it > 0 }

        val id = string("id", 300) ?: return null
        val url = safe(base, string("url", 2000)) ?: return null
        val license = string("license", 300)
        val album = string("album")
        return RemoteTrack(
            id = id,
            // Sin campo de título (fuente deducida) se usa el nombre del archivo.
            title = string("title")?.takeIf { manifest.fields["title"] != manifest.fields["url"] } ?: fileName(url),
            quality = AudioQuality(
                format = string("format", 8)?.lowercase()?.takeIf { it in Documents.AUDIO }
                    ?: Documents.audioFormat(string("format", 40).orEmpty(), url),
                bitrateKbps = number("bitrate_kbps")?.toInt(),
                sampleRate = number("sample_rate")?.toInt(),
                bitDepth = number("bit_depth")?.toInt(),
                sizeBytes = number("size_bytes"),
            ),
            artist = string("artist"),
            albumArtist = string("album_artist"),
            album = album,
            albumId = album,
            trackNumber = number("track")?.toInt(),
            discNumber = number("disc")?.toInt(),
            year = number("year")?.toInt(),
            genre = string("genre"),
            durationMs = number("duration_seconds")?.times(1000),
            artworkRef = safe(base, string("cover", 2000)),
            locator = url,
            license = license,
            downloadable = mayDownload(raw("download"), license),
        )
    }

    /** Descargar exige permiso explícito del publicador y una licencia declarada. */
    internal open fun mayDownload(declared: Any?, license: String?): Boolean = declared == true && license != null

    override fun artwork(ref: String): ByteArray = picture(ref)

    override fun stream(track: TrackRef) = media(track.locator)

    override fun download(track: TrackRef) = stream(track)

    private companion object {
        const val MAX_ITEMS = 5_000
        val FIELDS = listOf(
            "id", "title", "url", "artist", "album", "album_artist", "cover", "format", "bitrate_kbps",
            "sample_rate", "bit_depth", "size_bytes", "duration_seconds", "track", "disc", "year", "genre",
            "license", "download",
        )
    }
}

internal fun fileName(url: String): String {
    val name = url.substringBefore('?').trimEnd('/').substringAfterLast('/')
    val decoded = runCatching { URLDecoder.decode(name.replace("+", "%2B"), "UTF-8") }.getOrDefault(name)
    return decoded.substringBeforeLast('.').ifBlank { url }
}

/** Ruta con puntos, por ejemplo `data.items.0.name`. Vacía = el propio documento. Nada de expresiones. */
internal fun lookup(root: Any?, path: String): Any? {
    if (path.isEmpty()) return root
    val parts = path.split('.')
    if (parts.size > 8) return null
    return parts.fold(root) { value, part ->
        val next = when (value) {
            is JSONObject -> value.opt(part)
            is JSONArray -> part.toIntOrNull()?.let { value.opt(it) }
            else -> null
        }
        next?.takeIf { it != JSONObject.NULL }
    }
}
