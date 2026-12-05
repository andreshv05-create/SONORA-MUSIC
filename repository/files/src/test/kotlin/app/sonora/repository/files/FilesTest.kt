package app.sonora.repository.files

import app.sonora.repository.api.HttpClient
import app.sonora.repository.api.HttpRequest
import app.sonora.repository.api.HttpResponse
import app.sonora.repository.api.HttpTransport
import java.io.File
import java.net.InetAddress
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FilesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val sent = mutableListOf<HttpRequest>()

    private fun client(pages: Map<String, Pair<String, String>>) = HttpClient(
        resolve = { listOf(InetAddress.getByName("93.184.216.34")) },
        transport = HttpTransport { request ->
            sent += request
            val page = pages[request.url]
            if (page == null) {
                HttpResponse(404, emptyMap(), "".byteInputStream())
            } else {
                val bytes = page.second.toByteArray()
                HttpResponse(200, mapOf("content-type" to page.first, "content-length" to "${bytes.size}"), bytes.inputStream())
            }
        },
    )

    private fun gitSha(text: String) = MessageDigest.getInstance("SHA-1")
        .digest("blob ${text.toByteArray().size}\u0000$text".toByteArray()).joinToString("") { "%02x".format(it) }

    private val tree = """{"truncated":false,"tree":[
        {"path":"src","type":"tree","sha":"0"},
        {"path":"src/app.py","type":"blob","sha":"${gitSha("print(1)")}","size":8},
        {"path":"raro.xyz","type":"blob","sha":"${gitSha("???")}","size":3},
        {"path":"falta.js","type":"blob","sha":"${"a".repeat(40)}","size":4}]}"""

    private fun github(description: String = "Utilidades") = mapOf(
        "https://api.github.com/repos/ana/cosas" to
            ("application/json" to """{"default_branch":"main","description":"$description"}"""),
        "https://api.github.com/repos/ana/cosas/git/trees/main?recursive=1" to ("application/json" to tree),
        "https://raw.githubusercontent.com/ana/cosas/main/src/app.py" to ("text/plain" to "print(1)"),
        "https://raw.githubusercontent.com/ana/cosas/main/raro.xyz" to ("application/octet-stream" to "???"),
    )

    @Test
    fun downloadsEveryKindOfFileAndOneFailureDoesNotStopTheRest() {
        val http = client(github())
        val repository = RepositoryAnalyzer(http).analyze("https://github.com/ana/cosas", "", false)
        assertEquals(listOf("src/app.py", "raro.xyz", "falta.js"), repository.files.map { it.path })
        val root = folder.newFolder()
        val results = repository.files.map { file ->
            runCatching { FileDownloader(http).download(repository, file, root, "") { _, _ -> true } }
        }
        assertEquals(listOf(true, true, false), results.map { it.isSuccess })
        assertTrue(results[0].getOrThrow()!!.verified)
        assertEquals("print(1)", File(root, "src/app.py").readText())
        assertFalse(File(root, "falta.js").exists())
    }

    @Test
    fun aWrongHashIsNotKept() {
        val http = client(github() + ("https://raw.githubusercontent.com/ana/cosas/main/raro.xyz" to ("a/b" to "otro")))
        val repository = RepositoryAnalyzer(http).analyze("https://github.com/ana/cosas", "", false)
        val root = folder.newFolder()
        try {
            FileDownloader(http).download(repository, repository.files[1], root, "") { _, _ -> true }
            fail()
        } catch (e: HashMismatch) {
            assertEquals(emptyList<File>(), root.walk().filter { it.isFile }.toList())
        }
    }

    @Test
    fun tokensGoOnlyToTheirOwnServer() {
        val sha = gitSha("print(1)")
        val http = client(
            github() + ("https://api.github.com/repos/ana/cosas/git/blobs/$sha" to ("a/b" to "print(1)")) +
                ("https://otro.org/a.bin" to ("a/b" to "x")),
        )
        val repository = RepositoryAnalyzer(http).analyze("https://github.com/ana/cosas", "secreto", false)
        assertEquals("Bearer secreto", sent.first().headers["Authorization"])
        val root = folder.newFolder()
        FileDownloader(http).download(repository, repository.files[0], root, "secreto") { _, _ -> true }
        assertEquals("application/vnd.github.raw+json", sent.last().headers["Accept"])
        FileDownloader(http).download(repository, RemoteFile("a.bin", "https://otro.org/a.bin"), root, "secreto") { _, _ -> true }
        assertNull(sent.last().headers["Authorization"])
    }

    @Test
    fun gitlabFollowsPagesWithItsToken() {
        val api = "https://gitlab.com/api/v4/projects/grupo%2Fproyecto"
        val first = "$api/repository/tree?recursive=true&per_page=100&pagination=keyset&ref=main"
        val http = client(
            mapOf(
                api to ("application/json" to """{"default_branch":"main"}"""),
                first to ("application/json" to """[{"id":"${gitSha("a")}","type":"blob","path":"a.kt"}]"""),
            ),
        )
        val repository = RepositoryAnalyzer(http).analyze("https://gitlab.com/grupo/proyecto", "t", false)
        assertEquals("$api/repository/blobs/${gitSha("a")}/raw", repository.files.single().url)
        assertEquals("t", sent.first().headers["PRIVATE-TOKEN"])
    }

    @Test
    fun onlyTheEntriesThatSayTheyRipProtectedMusicAreExcluded() {
        val registry = """{"extensions":[
            {"id":"tidal-web","description":"Download FLAC from Tidal","download_url":"https://ejemplo.org/p/tidal.sflx"},
            {"id":"letras","description":"Lyrics provider","download_url":"https://ejemplo.org/p/letras.sflx"},
            {"id":"spotify-meta","description":"Spotify metadata and covers","download_url":"p/meta.js"}]}"""
        val http = client(mapOf("https://ejemplo.org/registry.json" to ("application/json" to registry)))
        val repository = RepositoryAnalyzer(http).analyze("https://ejemplo.org/registry.json", "", false)
        val status = repository.files.associate { it.path to it.status }
        assertEquals(FileStatus.EXCLUDED, status["p/tidal.sflx"])
        assertEquals(FileStatus.AVAILABLE, status["p/letras.sflx"])
        assertEquals(FileStatus.AVAILABLE, status["p/meta.js"])
        assertEquals(FileStatus.AVAILABLE, status["registry.json"])
        assertTrue(ContentPolicy.excludes("SpotiFLAC mobile"))
        assertFalse(ContentPolicy.excludes("Download manager for my own server"))
        assertTrue(github("Download music from Spotify").let { pages ->
            RepositoryAnalyzer(client(pages)).analyze("https://github.com/ana/cosas", "", false)
        }.files.all { it.status == FileStatus.EXCLUDED })
    }

    @Test
    fun aRegistryInsideARepositoryExcludesItsPackages() {
        val registry = """{"extensions":[
            {"id":"beatport","category":"download","tags":["beatport","flac"]},
            {"id":"jiosaavn","description":"Searches and downloads JioSaavn AAC tracks","category":"download"},
            {"id":"jellyfin","category":"download","description":"Self-hosted server"}]}"""
        val names = listOf("registry.json", "beatport.sflx", "src/jiosaavn/index.js", "jellyfin.sflx")
        val list = names.joinToString(",") { """{"path":"$it","type":"blob","sha":"${gitSha(it)}"}""" }
        val http = client(
            mapOf(
                "https://api.github.com/repos/ana/cosas" to ("application/json" to """{"default_branch":"main"}"""),
                "https://api.github.com/repos/ana/cosas/git/trees/main?recursive=1" to
                    ("application/json" to """{"tree":[$list]}"""),
                "https://api.github.com/repos/ana/cosas/git/blobs/${gitSha("registry.json")}" to ("application/json" to registry),
            ),
        )
        val files = RepositoryAnalyzer(http).analyze("https://github.com/ana/cosas", "", false).files
        assertEquals(
            listOf(FileStatus.AVAILABLE, FileStatus.EXCLUDED, FileStatus.EXCLUDED, FileStatus.AVAILABLE),
            files.map { it.status },
        )
    }

    @Test
    fun anyDirectFileIsAccepted() {
        val http = client(mapOf("https://ejemplo.org/paquete.apk" to ("application/vnd.android.package-archive" to "PK")))
        val repository = RepositoryAnalyzer(http).analyze("https://ejemplo.org/paquete.apk", "", false)
        assertEquals("paquete.apk", repository.files.single().path)
    }

    @Test
    fun dangerousPathsAreRejected() {
        assertNull(SafePath.clean("../fuera"))
        assertNull(SafePath.clean("a/../../fuera"))
        assertNull(SafePath.clean("/etc/passwd"))
        assertNull(SafePath.clean("C:\\x"))
        assertEquals(".github/ci.yml", SafePath.clean("./.github/ci.yml"))
    }

    private fun zip(vararg entries: Pair<String, ByteArray>): File {
        val file = folder.newFile()
        ZipOutputStream(file.outputStream()).use { out ->
            entries.forEach { (name, data) ->
                out.putNextEntry(ZipEntry(name))
                out.write(data)
            }
        }
        return file
    }

    @Test
    fun zipExtractsSafelyOrNotAtAll() {
        val target = File(folder.newFolder(), "x")
        assertEquals(2, Zip.extract(zip("a.txt" to byteArrayOf(1), "d/b.bin" to byteArrayOf(2)), target).files)
        assertArrayEquals(byteArrayOf(2), File(target, "d/b.bin").readBytes())
        for (bad in listOf(zip("ok" to byteArrayOf(1), "../fuera" to byteArrayOf(1)), zip("g" to ByteArray(2_000)), folder.newFile())) {
            try {
                Zip.extract(bad, target, maxBytes = 1_000)
                fail()
            } catch (e: UnsafeArchive) {
                assertFalse(target.exists())
            }
        }
        assertFalse(File(target.parentFile, "fuera").exists())
    }

    @Test
    fun theStateSurvivesARestartAndRepositoriesAreIsolated() {
        val base = folder.newFolder()
        val one = FileRepository("1", "https://a.org", SourceKind.WEB, "uno", files = listOf(RemoteFile("f", "https://a.org/f", status = FileStatus.QUEUED)))
        FileStore(base).apply {
            save(one)
            save(FileRepository("2", "https://b.org", SourceKind.WEB, "dos", addedAt = 1))
        }
        File(base, "2/estado.json").writeText("dañado")
        assertEquals(listOf(one), FileStore(base).all())
    }
}
