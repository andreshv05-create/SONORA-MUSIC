package app.sonora.repository.openformats

import app.sonora.repository.api.AudioQuality
import app.sonora.repository.api.Documents
import app.sonora.repository.api.Probe
import app.sonora.repository.api.Problem
import app.sonora.repository.api.RemoteTrack
import app.sonora.repository.api.SourceException
import app.sonora.repository.api.SourceInfo
import org.w3c.dom.Element

/** Atom 1.0 (RFC 4287) con audio en `<link rel="enclosure">`. */
class AtomProvider : PlaylistProvider() {
    override val type = "atom"
    override val label = "Feed Atom con audio"
    override val detectionOrder = 6

    override fun recognizes(document: Probe): Boolean {
        val start = document.text.take(2_000)
        return start.contains("<feed") && start.contains("http://www.w3.org/2005/Atom")
    }

    override fun parse(probe: Probe): Parsed {
        val root = parseXml(probe.text)
        if (root.tagName != "feed") throw SourceException(Problem.NOT_RECOGNIZED)
        val title = root.value("title", 80)
        val author = author(root)
        val entries = root.children("entry").mapNotNull { item ->
            val link = item.children("link").firstOrNull {
                it.getAttribute("rel") == "enclosure" && it.getAttribute("type").startsWith("audio/")
            } ?: return@mapNotNull null
            val location = link.getAttribute("href").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val mime = link.getAttribute("type")
            val size = link.getAttribute("length").toLongOrNull()?.takeIf { it > 0 }
            val id = item.value("id", 2000)
            // RFC 4946: licencia de la entrada o, si no tiene, la del feed.
            val license = license(item) ?: license(root)
            val name = item.value("title")
            val artist = author(item) ?: author
            Entry(location, null) { url, _ ->
                RemoteTrack(
                    id = Documents.stableId(id ?: url),
                    title = name ?: url.substringAfterLast('/'),
                    quality = AudioQuality(Documents.audioFormat(mime, url), sizeBytes = size),
                    artist = artist,
                    album = title,
                    albumId = title,
                    license = license,
                    locator = url,
                )
            }
        }
        return Parsed(
            SourceInfo(name = title, description = root.value("subtitle", 300), owner = author, version = "Atom 1.0"),
            entries,
        )
    }

    private fun license(element: Element): String? = element.children("link")
        .firstOrNull { it.getAttribute("rel") == "license" }?.getAttribute("href")?.takeIf { it.isNotBlank() }

    private fun author(element: Element): String? = element.children("author").firstOrNull()?.value("name", 80)
}
