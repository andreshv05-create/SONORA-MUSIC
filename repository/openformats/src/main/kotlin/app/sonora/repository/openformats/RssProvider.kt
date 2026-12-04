package app.sonora.repository.openformats

import app.sonora.repository.api.AudioQuality
import app.sonora.repository.api.Documents
import app.sonora.repository.api.Probe
import app.sonora.repository.api.Problem
import app.sonora.repository.api.RemoteTrack
import app.sonora.repository.api.SourceException
import app.sonora.repository.api.SourceInfo
import org.w3c.dom.Element

/** RSS 2.0 con adjuntos de audio (`enclosure`), como los pódcast y muchos sellos libres. */
class RssProvider : PlaylistProvider() {
    override val type = "rss"
    override val label = "Feed RSS con audio"
    override val detectionOrder = 4

    override fun recognizes(document: Probe): Boolean = document.text.take(2_000).contains("<rss")

    override fun parse(probe: Probe): Parsed {
        val root = parseXml(probe.text)
        val channel = root.children("channel").firstOrNull()
            ?.takeIf { root.tagName == "rss" }
            ?: throw SourceException(Problem.NOT_RECOGNIZED)
        val title = channel.value("title", 80)
        val author = channel.value("itunes:author", 80)
        val cover = image(channel)
        val entries = channel.children("item").mapNotNull { item ->
            val enclosure = item.children("enclosure").firstOrNull { it.getAttribute("type").startsWith("audio/") }
                ?: return@mapNotNull null
            val location = enclosure.getAttribute("url").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val mime = enclosure.getAttribute("type")
            val size = enclosure.getAttribute("length").toLongOrNull()?.takeIf { it > 0 }
            val guid = item.value("guid", 2000)
            // Módulo creativeCommons de RSS: la de la entrada manda sobre la del canal.
            val license = item.value("creativeCommons:license", 300) ?: channel.value("creativeCommons:license", 300)
            val name = item.value("title")
            val artist = item.value("itunes:author") ?: author
            val duration = seconds(item.value("itunes:duration"))?.times(1000)
            Entry(location, image(item) ?: cover) { url, picture ->
                RemoteTrack(
                    id = Documents.stableId(guid ?: url),
                    title = name ?: url.substringAfterLast('/'),
                    quality = AudioQuality(Documents.audioFormat(mime, url), sizeBytes = size),
                    artist = artist,
                    album = title,
                    albumId = title,
                    durationMs = duration,
                    artworkRef = picture,
                    license = license,
                    locator = url,
                )
            }
        }
        return Parsed(
            SourceInfo(
                name = title,
                description = channel.value("description", 300),
                owner = author,
                imageUrl = cover,
                version = "RSS " + root.getAttribute("version"),
            ),
            entries,
        )
    }

    private fun image(element: Element): String? =
        element.children("itunes:image").firstOrNull()?.getAttribute("href")?.takeIf { it.isNotBlank() }
            ?: element.children("image").firstOrNull()?.value("url", 2000)

    /** `itunes:duration` admite segundos, mm:ss o hh:mm:ss. */
    private fun seconds(text: String?): Long? {
        val parts = text?.split(':')?.map { it.trim().toDoubleOrNull() ?: return null } ?: return null
        if (parts.size > 3) return null
        return parts.fold(0.0) { total, part -> total * 60 + part }.toLong().takeIf { it > 0 }
    }
}
