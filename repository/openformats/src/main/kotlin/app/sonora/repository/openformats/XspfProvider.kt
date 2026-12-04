package app.sonora.repository.openformats

import app.sonora.repository.api.AudioQuality
import app.sonora.repository.api.Documents
import app.sonora.repository.api.Probe
import app.sonora.repository.api.Problem
import app.sonora.repository.api.RemoteTrack
import app.sonora.repository.api.SourceException
import app.sonora.repository.api.SourceInfo

/** XSPF, el formato abierto de listas de Xiph (https://www.xspf.org/spec). */
class XspfProvider : PlaylistProvider() {
    override val type = "xspf"
    override val label = "Lista XSPF"
    override val detectionOrder = 3

    override fun recognizes(document: Probe): Boolean {
        val start = document.text.take(2_000)
        return start.contains("<playlist") && start.contains("http://xspf.org/ns/0/")
    }

    override fun parse(probe: Probe): Parsed {
        val root = parseXml(probe.text)
        if (root.tagName != "playlist") throw SourceException(Problem.NOT_RECOGNIZED)
        val tracks = root.children("trackList").firstOrNull()?.children("track").orEmpty()
        val license = root.value("license", 300)
        val entries = tracks.mapNotNull { track ->
            val location = track.value("location", 2000) ?: return@mapNotNull null
            val title = track.value("title")
            val artist = track.value("creator")
            val album = track.value("album")
            val number = track.value("trackNum")?.toIntOrNull()?.takeIf { it > 0 }
            val duration = track.value("duration")?.toLongOrNull()?.takeIf { it > 0 }
            Entry(location, track.value("image", 2000)) { url, image ->
                RemoteTrack(
                    id = Documents.stableId(url),
                    title = title ?: url.substringAfterLast('/').substringBeforeLast('.'),
                    quality = AudioQuality(Documents.audioFormat("", url)),
                    artist = artist,
                    album = album,
                    albumId = album,
                    trackNumber = number,
                    durationMs = duration,
                    artworkRef = image,
                    license = license,
                    locator = url,
                )
            }
        }
        return Parsed(
            SourceInfo(
                name = root.value("title", 80),
                description = root.value("annotation", 300),
                owner = root.value("creator", 80),
                imageUrl = root.value("image", 2000),
                version = "XSPF " + root.getAttribute("version"),
            ),
            entries,
        )
    }
}
