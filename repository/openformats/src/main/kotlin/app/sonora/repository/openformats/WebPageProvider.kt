package app.sonora.repository.openformats

import app.sonora.repository.api.AudioQuality
import app.sonora.repository.api.CommercialServices
import app.sonora.repository.api.Documents
import app.sonora.repository.api.Probe
import app.sonora.repository.api.Problem
import app.sonora.repository.api.RemoteTrack
import app.sonora.repository.api.SourceException
import app.sonora.repository.api.SourceInfo
import java.net.URLDecoder

/**
 * Página o listado de carpeta con enlaces directos a archivos de audio (`<a href>`, `<audio>`, `<source>`).
 * No ejecuta JavaScript, no recorre otras páginas y solo reproduce.
 */
class WebPageProvider : PlaylistProvider() {
    override val type = "web"
    override val label = "Página con enlaces de audio"
    override val detectionOrder = 9
    override val isGuess = true

    override fun recognizes(document: Probe): Boolean = isPage(document) && links(document).isNotEmpty()

    override fun parse(probe: Probe): Parsed {
        if (!isPage(probe) || CommercialServices.matches(probe.url)) throw SourceException(Problem.NOT_RECOGNIZED)
        val title = Regex("<title[^>]*>(.*?)</title>", OPTIONS).find(probe.text)?.groupValues?.get(1)
        val entries = links(probe).map { (location, label) ->
            Entry(location, null) { url, _ ->
                val file = url.substringBefore('?').substringAfterLast('/')
                val decoded = runCatching { URLDecoder.decode(file.replace("+", "%2B"), "UTF-8") }.getOrDefault(file)
                RemoteTrack(
                    id = Documents.stableId(url),
                    title = label ?: decoded.substringBeforeLast('.'),
                    quality = AudioQuality(Documents.audioFormat("", url)),
                    locator = url,
                )
            }
        }
        return Parsed(SourceInfo(name = title?.let(::plain)?.take(80)), entries)
    }

    private fun isPage(probe: Probe): Boolean {
        val start = probe.text.trimStart().take(100).lowercase()
        return probe.contentType == "text/html" || start.startsWith("<!doctype html") || start.startsWith("<html")
    }

    /** Dirección y texto del enlace (null si es el propio nombre del archivo). */
    private fun links(probe: Probe): List<Pair<String, String?>> {
        val found = LinkedHashMap<String, String?>()
        val text = probe.text.take(2_000_000)
        fun add(address: String, label: String?) {
            val location = address.replace("&amp;", "&").trim()
            val path = location.substringBefore('?').substringBefore('#')
            if (path.substringAfterLast('/').substringAfterLast('.', "").lowercase() !in Documents.AUDIO) return
            if (CommercialServices.matches(location) || found.size >= 5_000) return
            val name = label?.takeIf { it.isNotEmpty() && !it.lowercase().endsWith("." + path.substringAfterLast('.')) }
            if (found[location] == null) found[location] = name
        }
        Regex("<a\\b[^>]*?\\shref\\s*=\\s*([\"'])(.*?)\\1[^>]*>(.{0,300}?)</a>", OPTIONS).findAll(text)
            .forEach { add(it.groupValues[2], plain(it.groupValues[3]).take(300)) }
        Regex("<(?:audio|source)\\b[^>]*?\\ssrc\\s*=\\s*([\"'])(.*?)\\1", OPTIONS).findAll(text)
            .forEach { add(it.groupValues[2], null) }
        return found.map { it.key to it.value }
    }

    private fun plain(html: String): String = html.replace(Regex("<[^>]*>"), " ")
        .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<")
        .replace("&gt;", ">").replace("&nbsp;", " ").replace(Regex("\\s+"), " ").trim()

    private companion object {
        val OPTIONS = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    }
}
