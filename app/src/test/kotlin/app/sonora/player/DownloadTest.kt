package app.sonora.player

import app.sonora.repository.api.HttpClient
import app.sonora.repository.api.HttpRequest
import app.sonora.repository.api.HttpResponse
import app.sonora.repository.api.HttpTransport
import app.sonora.repository.api.MediaRequest
import app.sonora.repository.api.Problem
import app.sonora.repository.api.SourceException
import app.sonora.repository.api.safeName
import app.sonora.repository.api.transfer
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val data = ByteArray(200_000) { (it % 251).toByte() }
    private val sent = mutableListOf<HttpRequest>()

    private fun client(answer: (HttpRequest) -> HttpResponse) = HttpClient(
        transport = HttpTransport {
            sent += it
            answer(it)
        },
    )

    private fun full(body: ByteArray = data, length: Int = data.size, type: String = "audio/flac") = HttpResponse(
        200,
        mapOf("content-type" to type, "content-length" to "$length", "etag" to "\"v1\""),
        body.inputStream(),
    )

    private fun partialResponse(from: Int) = HttpResponse(
        206,
        mapOf("content-type" to "audio/flac", "content-range" to "bytes $from-${data.size - 1}/${data.size}"),
        data.copyOfRange(from, data.size).inputStream(),
    )

    private fun HttpClient.run(
        partial: File,
        validator: String? = null,
        keepGoing: (Long) -> Boolean = { true },
    ) = transfer(
        MediaRequest("https://ejemplo.org/a.flac"), partial, validator, null, 1_000_000, { 1_000_000 },
    ) { bytes, _, _ -> keepGoing(bytes) }

    private fun failure(block: () -> Unit): Problem {
        try {
            block()
        } catch (e: SourceException) {
            return e.problem
        }
        fail("Se esperaba un error")
        throw AssertionError()
    }

    @Test
    fun savesTheOriginalBytes() {
        val file = folder.newFile()
        assertTrue(client { full() }.run(file))
        assertArrayEquals(data, file.readBytes())
        assertNull(sent.single().headers["Range"])
    }

    @Test
    fun pausingKeepsWhatWasSavedAndResumingAsksForTheRest() {
        val file = folder.newFile()
        assertFalse(client { full() }.run(file) { it < 60_000 })
        val saved = file.length().toInt()
        assertTrue(saved in 60_000 until data.size)

        sent.clear()
        assertTrue(client { partialResponse(saved) }.run(file, "\"v1\""))
        assertEquals("bytes=$saved-", sent.single().headers["Range"])
        assertEquals("\"v1\"", sent.single().headers["If-Range"])
        assertArrayEquals(data, file.readBytes())
    }

    @Test
    fun startsOverWhenTheServerSendsTheWholeFile() {
        val file = folder.newFile().apply { writeBytes(ByteArray(500) { 7 }) }
        assertTrue(client { full() }.run(file, "\"viejo\""))
        assertArrayEquals(data, file.readBytes())
    }

    @Test
    fun startsOverWhenTheRangeIsRefused() {
        val file = folder.newFile().apply { writeBytes(ByteArray(500) { 7 }) }
        val client = client { if (it.headers["Range"] != null) HttpResponse(416, emptyMap(), data.inputStream()) else full() }
        assertTrue(client.run(file, "\"v1\""))
        assertEquals(2, sent.size)
        assertArrayEquals(data, file.readBytes())
    }

    @Test
    fun withoutValidatorDoesNotMixVersions() {
        val file = folder.newFile().apply { writeBytes(ByteArray(500) { 7 }) }
        assertTrue(client { full() }.run(file))
        assertNull(sent.single().headers["Range"])
        assertArrayEquals(data, file.readBytes())
    }

    @Test
    fun aCutConnectionIsNotACompleteFile() {
        val file = folder.newFile()
        val client = client { full(data.copyOf(1_000)) }
        assertEquals(Problem.UNREACHABLE, failure { client.run(file) })
        assertEquals(1_000L, file.length())
    }

    @Test
    fun aWebPageOrATooLargeFileIsRejected() {
        val page = client { full(type = "text/html") }
        assertEquals(Problem.SERVER_ERROR, failure { page.run(folder.newFile()) })
        val huge = client { full(length = 5_000_000) }
        assertEquals(Problem.TOO_LARGE, failure { huge.run(folder.newFile()) })
    }

    @Test
    fun fileNamesAndEstimates() {
        assertEquals("AC DC Vol. 1", safeName("AC/DC: Vol. 1."))
        assertEquals("sin nombre", safeName(".."))
        assertEquals(5L, secondsLeft(500, 1_000, 100))
        assertNull(secondsLeft(500, -1, 100))
        assertNull(secondsLeft(500, 1_000, 0))
        assertEquals("1.5 MB", formatBytes(1_500_000))
    }
}
