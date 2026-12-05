package app.sonora.player

import app.sonora.repository.api.Analysis
import app.sonora.repository.api.audio
import app.sonora.repository.api.SourceException
import app.sonora.repository.api.MediaRequest
import app.sonora.repository.api.ImportedRepository
import app.sonora.repository.api.ConfigImport
import app.sonora.repository.api.Analyzer
import app.sonora.repository.api.AuthMethod
import app.sonora.repository.api.Capability
import app.sonora.repository.api.HttpClient
import app.sonora.repository.api.Licenses
import app.sonora.repository.api.HttpRequest
import app.sonora.repository.api.HttpResponse
import app.sonora.repository.api.Problem
import app.sonora.repository.api.ProviderRegistry
import app.sonora.repository.api.Rejection
import app.sonora.repository.api.Resolver
import app.sonora.repository.api.SourceConfig
import app.sonora.repository.api.UrlPolicy
import java.io.IOException
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Los casos de "Analizar" con respuestas HTTP simuladas. */
class AnalyzerTest {
    private class Page(
        val body: String = "",
        val type: String = "application/json",
        val status: Int = 200,
        val location: String? = null,
        /** Valor de Authorization exigido. */
        val auth: String? = null,
    )

    private val requests = mutableListOf<HttpRequest>()

    private fun analyze(
        url: String,
        vararg pages: Pair<String, Page>,
        auth: AuthMethod = AuthMethod.NONE,
        username: String = "",
        secret: String = "",
        allowHttp: Boolean = false,
    ): Analysis {
        val site = pages.toMap()
        val resolve: Resolver = { host ->
            listOf(InetAddress.getByName(if (host == "interno.test") "192.168.1.1" else "93.184.216.34"))
        }
        val http = HttpClient(resolve) { request ->
            requests += request
            if (request.url.startsWith("https://down.test")) throw IOException("sin red")
            val page = site[request.url]
                ?: if (request.url.substringBefore('?').substringAfterLast('.') in audioFiles) {
                    Page("ID3", "audio/mpeg")
                } else {
                    Page(status = 404)
                }
            val allowed = page.auth == null || request.headers["Authorization"] == page.auth
            val status = if (allowed) page.status else 401
            val headers = buildMap {
                put("content-type", page.type)
                page.location?.let { put("location", it) }
            }
            HttpResponse(status, headers, page.body.byteInputStream())
        }
        val analyzer = Analyzer(ProviderRegistry.installed(), http)
        return analyzer.analyze(SourceConfig(url, username, secret, auth, allowHttp))
    }

    private val audioFiles = setOf("flac", "mp3", "opus", "wav", "m4a", "ogg")

    private val feed = """{"version":"https://jsonfeed.org/version/1.1","title":"Libre","items":[
        {"id":"1","title":"Uno","attachments":[{"url":"a.flac","mime_type":"audio/flac"}]}]}"""

    private fun found(analysis: Analysis): Analysis.Found {
        assertTrue("$analysis ${(analysis as? Analysis.Rejected)?.reason}", analysis is Analysis.Found)
        return analysis as Analysis.Found
    }

    private fun rejected(analysis: Analysis) = (analysis as Analysis.Rejected).let { it.reason to it.problem }

    @Test
    fun validUrlNeedsNoExtensionAndMayComeWithText() {
        val result = found(analyze("Mira esto: https://a.test/musica", "https://a.test/musica" to Page(feed, "text/plain")))
        assertEquals("jsonfeed", result.factory.type)
        assertEquals("Libre", result.info.name)
        assertEquals(listOf("Uno"), result.tracks.map { it.title })
    }

    @Test
    fun invalidAndUnreachableAddresses() {
        for (bad in listOf("file:///etc/passwd", "javascript:alert(1)", "no es una url", "")) {
            assertEquals(bad, Rejection.PROBLEM to Problem.BAD_ADDRESS, rejected(analyze(bad)))
        }
        assertEquals(Rejection.PROBLEM to Problem.HTTP_NOT_ALLOWED, rejected(analyze("http://a.test/f")))
        assertEquals(Rejection.PROBLEM to Problem.UNREACHABLE, rejected(analyze("https://down.test/f")))
        assertEquals(Rejection.PROBLEM to Problem.NOT_RECOGNIZED, rejected(analyze("https://a.test/nada")))
    }

    @Test
    fun redirectsAreFollowedAndValidated() {
        val result = found(
            analyze(
                "https://a.test/corto",
                "https://a.test/corto" to Page(status = 302, location = "https://cdn.test/dir/feed"),
                "https://cdn.test/dir/feed" to Page(feed),
            ),
        )
        // Las rutas relativas parten de la dirección final.
        assertEquals("https://cdn.test/dir/a.flac", result.tracks.single().locator)
        assertEquals("https://a.test/corto", result.url)
        val internal = analyze("https://a.test/x", "https://a.test/x" to Page(status = 302, location = "https://interno.test/"))
        assertEquals(Rejection.PROBLEM to Problem.BLOCKED_ADDRESS, rejected(internal))
    }

    @Test
    fun serverOnAnotherHostIsOnlySuggested() {
        val result = analyze(
            "https://viejo.test",
            "https://viejo.test" to Page(status = 301, location = "https://nuevo.test/"),
            "https://nuevo.test/" to Page("<html></html>", "text/html"),
            "https://nuevo.test/System/Info/Public" to Page("""{"ProductName":"Jellyfin Server"}"""),
        )
        assertEquals("https://nuevo.test", (result as Analysis.Moved).url)
    }

    @Test
    fun jsonCanBeAnIndexCodeOrUnknown() {
        val index = analyze(
            "https://a.test/i",
            "https://a.test/i" to Page("""{"sonora_repositories":1,"repositories":[{"url":"https://b.test"}]}"""),
        )
        assertEquals("https://b.test", (index as Analysis.Index).entries.single().url)
        for (code in listOf(
            """[{"name":"x","url":"https://b.test/x.js"}]""",
            """{"extensions":[]}""",
            """[{"download_url":"https://b.test/y.apk"}]""",
        )) {
            assertEquals(code, Rejection.EXTENSIONS, rejected(analyze("https://a.test/e", "https://a.test/e" to Page(code))).first)
        }
        assertEquals(Rejection.UNKNOWN_JSON, rejected(analyze("https://a.test/u", "https://a.test/u" to Page("""{"hola":1}"""))).first)
    }

    @Test
    fun extensionRegistryIsRejectedWithoutProbingServers() {
        val url = "https://a.test/registry.json"
        val registry = """{"version":1,"extensions":[{"id":"x","download_url":"https://a.test/x.sflx"}]}"""
        assertEquals(Rejection.EXTENSIONS, rejected(analyze(url, url to Page(registry, "text/plain"))).first)
        assertEquals(listOf(url), requests.map { it.url })
    }

    private val manifest = """{"sonora_manifest":1,"id":"com.ejemplo","name":"Mi API","version":"2.0",
        "catalog":{"url":"api/tracks","items":"data.list","next":"data.next",
          "fields":{"id":"key","title":"name","artist":"by.name","url":"file","sample_rate":"hz","license":"lic","download":"free"}}}"""

    private val apiPage = """{"data":{"next":"tracks?page=2","list":[
        {"key":7,"name":"Siete","by":{"name":"Ana"},"file":"/audio/7.flac","hz":96000,"lic":"CC0","free":true}]}}"""

    @Test
    fun restApiDescribedByManifest() {
        val result = found(
            analyze(
                "https://a.test/sonora",
                "https://a.test/sonora" to Page(manifest),
                "https://a.test/api/tracks" to Page(apiPage),
            ),
        )
        assertEquals("manifest", result.factory.type)
        assertEquals("com.ejemplo", result.info.identifier)
        assertEquals(false, result.complete)
        assertTrue(Capability.DOWNLOAD in result.capabilities)
        val track = result.tracks.single()
        assertEquals(listOf("7", "Siete", "Ana", "flac"), listOf(track.id, track.title, track.artist, track.quality.format))
        assertEquals(96000, track.quality.sampleRate)
        assertEquals("https://a.test/audio/7.flac", track.locator)
        assertTrue(track.downloadable)
    }

    @Test
    fun relativeRedirectFromAnAddressWithoutPathStaysOnTheServer() {
        // Así responde la raíz de Jellyfin: «Location: web/».
        assertEquals("https://a.test:8096/web/", UrlPolicy.child("https://a.test:8096", "web/", false))
    }

    @Test
    fun catalogWhoseAudioDoesNotAnswerIsNotAccepted() {
        val url = "https://a.test/f"
        val result = analyze(url, url to Page(feed), "https://a.test/a.flac" to Page(status = 404))
        assertEquals(Rejection.AUDIO_UNAVAILABLE, (result as Analysis.Rejected).reason)
        val page = analyze(url, url to Page(feed), "https://a.test/a.flac" to Page("<html>", "text/html"))
        assertEquals(Rejection.AUDIO_UNAVAILABLE, (page as Analysis.Rejected).reason)
    }

    @Test
    fun audioRedirectIntoTheLocalNetworkIsBlocked() {
        val url = "https://a.test/f"
        val moved = Page(status = 302, location = "https://interno.test/a.flac")
        val result = analyze(url, url to Page(feed), "https://a.test/a.flac" to moved)
        assertEquals(Problem.BLOCKED_ADDRESS, (result as Analysis.Rejected).problem)
        assertTrue(requests.none { it.url.startsWith("https://interno.test") })
    }

    @Test
    fun audioStreamAsksForTheRangeAndSkipsWhenTheServerIgnoresIt() {
        val http = HttpClient { request ->
            requests += request
            HttpResponse(200, mapOf("content-type" to "audio/flac", "content-length" to "6"), "abcdef".byteInputStream())
        }
        http.audio(MediaRequest("https://a.test/x.flac"), allowHttp = false, position = 2).use {
            assertEquals(4L, it.length)
            assertEquals("cdef", it.body.readBytes().decodeToString())
        }
        assertEquals("bytes=2-", requests.last().headers["Range"])
        val plain = runCatching { http.audio(MediaRequest("http://a.test/x.flac"), allowHttp = false) }
        assertEquals(Problem.HTTP_NOT_ALLOWED, (plain.exceptionOrNull() as SourceException).problem)
    }

    @Test
    fun exportedRepositoriesCanBeImportedAndCarryNoCredentials() {
        val entry = ImportedRepository("https://a.test/f", "jsonfeed", "A", "yo", "", 5)
        val text = ConfigImport.write(listOf(entry))
        assertEquals(listOf(entry), ConfigImport.parse(text))
        assertTrue(listOf("password", "secret", "username", "allowHttp").none { it in text })
    }

    @Test
    fun remoteIndexCannotPointIntoTheLocalNetwork() {
        val text = """{"sonora_repositories":1,"repositories":[
            {"url":"https://music.test/a"},{"url":"https://interno.test/b"},{"url":"http://otro.test/c"}]}"""
        val result = analyze("https://a.test/i", "https://a.test/i" to Page(text))
        assertEquals(listOf("https://music.test/a"), (result as Analysis.Index).entries.map { it.url })
    }

    @Test
    fun unknownJsonWithAudioLinksIsUnderstood() {
        val text = """{"title":"Mi sello","result":{"canciones":[
            {"trackName":"Uno","artist":{"name":"Ana"},"album":"Disco","file":"audio/1.flac","art":1},
            {"trackName":"Dos","artist":{"name":"Eva"},"file":"audio/2.mp3?v=3"}]}}"""
        val result = found(analyze("https://a.test/datos", "https://a.test/datos" to Page(text)))
        assertEquals("autojson" to "Mi sello", result.factory.type to result.info.name)
        assertEquals(listOf("Uno", "Dos"), result.tracks.map { it.title })
        assertEquals(listOf("Ana", "Eva"), result.tracks.map { it.artist })
        assertEquals("https://a.test/audio/1.flac", result.tracks[0].locator)
        assertTrue(Capability.DOWNLOAD !in result.capabilities)
        assertTrue(result.tracks.none { it.downloadable })
    }

    @Test
    fun unknownJsonWithoutTitlesUsesTheFileName() {
        val text = """[{"src":"Mi%20tema.opus"}]"""
        val result = found(analyze("https://a.test/l", "https://a.test/l" to Page(text)))
        assertEquals("Mi tema", result.tracks.single().title)
    }

    @Test
    fun webPageWithAudioLinksIsUnderstood() {
        val html = """<html><head><title>Carpeta &amp; música</title></head><body>
            <a href="../">..</a> <a href="01%20Intro.flac">01 Intro.flac</a>
            <a href="/x/dos.mp3"><b>Segunda</b></a> <audio src="tres.ogg"></audio> <a href="foto.jpg">foto</a>
            <a href="https://api.deezer.com/a.mp3">no</a></body></html>"""
        val url = "https://a.test/musica/"
        val result = found(analyze(url, url to Page(html, "text/html")))
        assertEquals("web" to "Carpeta & música", result.factory.type to result.info.name)
        assertEquals(listOf("01 Intro", "Segunda", "tres"), result.tracks.map { it.title })
        assertEquals("https://a.test/musica/01%20Intro.flac", result.tracks[0].locator)
        assertTrue(Capability.DOWNLOAD !in result.capabilities)
    }

    @Test
    fun guessingIsNotAppliedToCommercialServices() {
        val url = "https://open.spotify.com/x"
        val html = """<html><a href="https://a.test/1.mp3">uno</a></html>"""
        val result = analyze(url, url to Page(html, "text/html"))
        assertEquals(Rejection.COMMERCIAL_SERVICE, (result as Analysis.Rejected).reason)
    }

    @Test
    fun atomFeedWithAudio() {
        val atom = """<?xml version="1.0"?><feed xmlns="http://www.w3.org/2005/Atom"><title>Radio</title>
            <author><name>Eva</name></author><entry><id>1</id><title>Uno</title>
            <link rel="enclosure" type="audio/mpeg" href="1.mp3" length="10"/></entry></feed>"""
        val result = found(analyze("https://a.test/atom", "https://a.test/atom" to Page(atom, "application/atom+xml")))
        assertEquals("atom", result.factory.type)
        assertEquals(listOf("Uno", "Eva"), result.tracks.single().let { listOf(it.title, it.artist) })
    }

    @Test
    fun downloadIsOfferedOnlyWithALicenseThatAllowsCopying() {
        fun rss(license: String) = """<?xml version="1.0"?><rss version="2.0"
            xmlns:creativeCommons="http://backend.userland.com/creativeCommonsRssModule"><channel><title>R</title>$license
            <item><title>Uno</title><enclosure url="1.mp3" type="audio/mpeg"/></item></channel></rss>"""
        val free = "<creativeCommons:license>https://creativecommons.org/licenses/by/4.0/</creativeCommons:license>"
        val open = found(analyze("https://a.test/r", "https://a.test/r" to Page(rss(free))))
        assertTrue(Capability.DOWNLOAD in open.capabilities)
        assertTrue(open.tracks.single().downloadable)
        val closed = found(analyze("https://a.test/r", "https://a.test/r" to Page(rss(""))))
        assertTrue(Capability.DOWNLOAD !in closed.capabilities)
        assertTrue(!closed.tracks.single().downloadable)
        val json = """[{"src":"1.mp3","license":"CC0-1.0"},{"src":"2.mp3","license":"Todos los derechos reservados"}]"""
        val guessed = found(analyze("https://a.test/j", "https://a.test/j" to Page(json)))
        assertEquals(listOf(true, false), guessed.tracks.map { it.downloadable })
        assertTrue(Licenses.allowsCopy("CC-BY-NC-SA-4.0"))
        assertTrue(!Licenses.allowsCopy("https://creativecommons.org.malo.test/licenses/by/4.0/"))
    }

    @Test
    fun manifestCannotQueryAnotherServer() {
        val other = manifest.replace("api/tracks", "https://otro.test/api")
        val result = analyze("https://a.test/m", "https://a.test/m" to Page(other))
        assertEquals(Rejection.PROBLEM to Problem.BLOCKED_ADDRESS, rejected(result))
        assertTrue(requests.none { it.url.startsWith("https://otro.test") })
    }

    @Test
    fun sameSourceWrittenDifferentlyIsDetectedAsDuplicate() {
        assertEquals(UrlPolicy.key("https://Music.test:443/nav/"), UrlPolicy.key("https://music.test/nav"))
        assertTrue(UrlPolicy.key("https://music.test/a") != UrlPolicy.key("https://music.test/b"))
    }

    @Test
    fun incompatibleContentExplainsWhy() {
        fun reason(body: String, type: String) = rejected(analyze("https://a.test/z", "https://a.test/z" to Page(body, type))).first
        assertEquals(Rejection.WEB_PAGE, reason("<!DOCTYPE html><html><body>Hola</body></html>", "text/html"))
        assertEquals(Rejection.BINARY_FILE, reason("xx", "audio/flac"))
        assertEquals(Rejection.HLS_STREAM, reason("#EXTM3U\n#EXT-X-VERSION:3\n", "application/vnd.apple.mpegurl"))
        assertEquals(Rejection.UNKNOWN_FORMAT, reason("hola", "text/plain"))
        assertEquals(Rejection.NO_AUDIO, reason("""<rss version="2.0"><channel><title>Noticias</title></channel></rss>""", "text/xml"))
    }

    @Test
    fun authenticationIsRequestedAndStaysOnItsHost() {
        val basic = "Basic " + java.util.Base64.getEncoder().encodeToString("ana:clave".toByteArray())
        val pages = arrayOf("https://a.test/privado" to Page(feed, auth = basic))
        val asked = analyze("https://a.test/privado", *pages) as Analysis.NeedsAuth
        assertEquals(false, asked.wrong)
        val wrong = analyze("https://a.test/privado", *pages, auth = AuthMethod.PASSWORD, username = "ana", secret = "mala")
        assertEquals(true, (wrong as Analysis.NeedsAuth).wrong)
        val ok = found(analyze("https://a.test/privado", *pages, auth = AuthMethod.PASSWORD, username = "ana", secret = "clave"))
        assertEquals(AuthMethod.PASSWORD, ok.auth)

        requests.clear()
        val moved = analyze(
            "https://a.test/r",
            "https://a.test/r" to Page(status = 302, location = "https://ladron.test/f", auth = "Bearer t"),
            "https://ladron.test/f" to Page(feed),
            auth = AuthMethod.API_KEY,
            secret = "t",
        )
        assertEquals("https://ladron.test/f", (moved as Analysis.Moved).url)
        assertTrue(requests.filter { "ladron" in it.url }.none { "Authorization" in it.headers })
    }

    @Test
    fun manifestWithTokenAsksForIt() {
        val locked = manifest.replace("\"id\":\"com.ejemplo\",", "\"auth\":{\"type\":\"bearer\"},")
        val pages = arrayOf(
            "https://a.test/m" to Page(locked),
            "https://a.test/api/tracks" to Page(apiPage, auth = "Bearer secreto"),
        )
        assertTrue(analyze("https://a.test/m", *pages) is Analysis.NeedsAuth)
        found(analyze("https://a.test/m", *pages, auth = AuthMethod.API_KEY, secret = "secreto"))
    }

    @Test
    fun openFeedAndPlaylistFormats() {
        val rss = """<?xml version="1.0" encoding="UTF-8"?><rss version="2.0"><channel><title>Sello</title>
            <item><title>Canción</title><guid>g1</guid><itunes:duration>1:05</itunes:duration>
            <enclosure url="c.mp3" type="audio/mpeg" length="10"/></item></channel></rss>"""
        val xspf = """<?xml version="1.0"?><playlist version="1" xmlns="http://xspf.org/ns/0/"><title>Lista</title>
            <trackList><track><location>d.ogg</location><title>De</title><creator>Eva</creator></track></trackList></playlist>"""
        val m3u = "#EXTM3U\n#PLAYLIST:Mezcla\n#EXTINF:12,Leo - Efe\nhttps://a.test/f.opus\n"
        val feedFromRss = found(analyze("https://a.test/1", "https://a.test/1" to Page(rss, "application/rss+xml")))
        assertEquals("rss" to 65_000L, feedFromRss.factory.type to feedFromRss.tracks.single().durationMs)
        assertEquals(false, Capability.DOWNLOAD in feedFromRss.capabilities)
        val list = found(analyze("https://a.test/2", "https://a.test/2" to Page(xspf, "application/xspf+xml")))
        assertEquals("Eva", list.tracks.single().artist)
        val simple = found(analyze("https://a.test/3", "https://a.test/3" to Page(m3u, "audio/x-mpegurl")))
        assertEquals(listOf("Mezcla", "Efe", "Leo"), listOf(simple.info.name, simple.tracks[0].title, simple.tracks[0].artist))
    }

    @Test
    fun webPageWithFeedLinkIsDiscovered() {
        val page = """<html><head><link rel="alternate" type="application/feed+json" href="/feed"></head></html>"""
        val result = found(
            analyze("https://a.test/", "https://a.test/" to Page(page, "text/html"), "https://a.test/feed" to Page(feed)),
        )
        assertEquals("https://a.test/feed", result.url)
    }

    @Test
    fun xmlWithEntitiesIsRefused() {
        val attack = """<?xml version="1.0"?><!DOCTYPE rss [<!ENTITY x SYSTEM "file:///etc/passwd">]><rss version="2.0"><channel/></rss>"""
        val result = analyze("https://a.test/x", "https://a.test/x" to Page(attack, "application/rss+xml"))
        assertTrue(result is Analysis.Rejected)
    }
}
