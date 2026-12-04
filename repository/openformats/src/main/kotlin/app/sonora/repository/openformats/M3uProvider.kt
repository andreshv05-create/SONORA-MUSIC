package app.sonora.repository.openformats

import app.sonora.repository.api.AudioQuality
import app.sonora.repository.api.Documents
import app.sonora.repository.api.Probe
import app.sonora.repository.api.Problem
import app.sonora.repository.api.RemoteTrack
import app.sonora.repository.api.SourceException
import app.sonora.repository.api.SourceInfo

/** Listas M3U/M3U8 de archivos de audio, con las etiquetas habituales `#EXTINF` y `#PLAYLIST`. */
class M3uProvider : PlaylistProvider() {
    override val type = "m3u"
    override val label = "Lista M3U"
    override val detectionOrder = 5

    override fun recognizes(document: Probe): Boolean {
        val text = document.text.trimStart()
        // `#EXT-X-` es una transmisión HLS, no un catálogo.
        if (text.contains("#EXT-X-")) return false
        return text.startsWith("#EXTM3U") || document.contentType.contains("mpegurl")
    }

    override fun parse(probe: Probe): Parsed {
        if (!recognizes(probe)) throw SourceException(Problem.NOT_RECOGNIZED)
        var name: String? = null
        var label: String? = null
        var seconds: Long? = null
        val entries = mutableListOf<Entry>()
        for (raw in probe.text.lineSequence()) {
            val line = raw.trim()
            when {
                line.startsWith("#PLAYLIST:") -> name = line.substringAfter(':').trim().take(80)
                line.startsWith("#EXTINF:") -> {
                    val data = line.substringAfter(':')
                    seconds = data.substringBefore(',').trim().substringBefore(' ').toDoubleOrNull()?.toLong()
                    label = data.substringAfter(',', "").trim().take(500)
                }
                line.isEmpty() || line.startsWith("#") -> Unit
                else -> {
                    val title = label?.takeIf { it.isNotEmpty() }
                        ?: line.substringBefore('?').substringAfterLast('/').substringBeforeLast('.')
                    val artist = title.substringBefore(" - ", "").takeIf { it.isNotEmpty() }
                    val duration = seconds?.takeIf { it > 0 }?.times(1000)
                    entries += Entry(line, null) { url, _ ->
                        RemoteTrack(
                            id = Documents.stableId(url),
                            title = if (artist == null) title else title.substringAfter(" - "),
                            quality = AudioQuality(Documents.audioFormat("", url)),
                            artist = artist,
                            durationMs = duration,
                            locator = url,
                        )
                    }
                    label = null
                    seconds = null
                }
            }
            if (entries.size >= 5_000) break
        }
        return Parsed(SourceInfo(name = name?.ifEmpty { null }, version = "M3U"), entries)
    }
}
