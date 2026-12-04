package app.sonora.repository.openformats

import app.sonora.repository.api.DownloadSource
import app.sonora.repository.api.Licenses
import app.sonora.repository.api.ArtworkSource
import app.sonora.repository.api.AuthMethod
import app.sonora.repository.api.Capability
import app.sonora.repository.api.CatalogSource
import app.sonora.repository.api.DocumentContext
import app.sonora.repository.api.HttpClient
import app.sonora.repository.api.Probe
import app.sonora.repository.api.ProviderFactory
import app.sonora.repository.api.RemoteTrack
import app.sonora.repository.api.Resolver
import app.sonora.repository.api.SourceConfig
import app.sonora.repository.api.SourceInfo
import app.sonora.repository.api.StreamingSource
import app.sonora.repository.api.TrackPage
import app.sonora.repository.api.TrackRef
import app.sonora.repository.api.UrlPolicy
import app.sonora.repository.api.implemented

/** Lo que se lee de una lista o feed, antes de validar sus direcciones. */
class Parsed(val info: SourceInfo, val entries: List<Entry>)

class Entry(val url: String, val image: String?, val track: (url: String, image: String?) -> RemoteTrack)

/**
 * Fuente formada por un solo documento. Solo permite descargar las pistas para las que el documento
 * declara una licencia que autorice copiarlas.
 */
class PlaylistSource(
    config: SourceConfig,
    http: HttpClient,
    private val parse: (Probe) -> Parsed,
    resolve: Resolver = http.resolve,
) : DocumentContext(config, http, resolve), CatalogSource, ArtworkSource, StreamingSource, DownloadSource {

    private fun read(): Pair<String, Parsed> {
        val probe = document(config.url)
        return probe.url to parse(probe)
    }

    override fun connect(): SourceInfo {
        val (base, parsed) = read()
        return parsed.info.copy(imageUrl = safe(base, parsed.info.imageUrl))
    }

    override fun capabilities(): Set<Capability> =
        if (catalog(null).tracks.any { it.downloadable }) implemented() else implemented() - Capability.DOWNLOAD

    override fun catalog(page: String?): TrackPage {
        val (base, parsed) = read()
        return TrackPage(
            parsed.entries.take(MAX_ENTRIES).mapNotNull { entry ->
                val url = safe(base, entry.url) ?: return@mapNotNull null
                val track = entry.track(url, safe(base, entry.image))
                track.copy(downloadable = Licenses.allowsCopy(track.license))
            },
        )
    }

    override fun artwork(ref: String): ByteArray = picture(ref)

    override fun stream(track: TrackRef) = media(track.locator)

    override fun download(track: TrackRef) = stream(track)

    private companion object {
        const val MAX_ENTRIES = 5_000
    }
}

abstract class PlaylistProvider : ProviderFactory {
    override val authMethods = listOf(AuthMethod.NONE, AuthMethod.PASSWORD, AuthMethod.API_KEY)
    override val isDocument = true

    internal abstract fun parse(probe: Probe): Parsed

    override fun normalize(address: String, allowHttp: Boolean): String = UrlPolicy.document(address, allowHttp)

    override fun create(config: SourceConfig, http: HttpClient): CatalogSource =
        PlaylistSource(config.copy(url = normalize(config.url, config.allowHttp)), http, ::parse)
}
