package app.sonora.repository.api

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Semaphore
import javax.net.ssl.SSLException

class HttpRequest(
    val url: String,
    val method: String = "GET",
    val headers: Map<String, String> = emptyMap(),
    val body: ByteArray? = null,
)

class HttpResponse(
    val status: Int,
    /** Nombres en minúsculas. */
    val headers: Map<String, String>,
    val body: InputStream,
    private val release: () -> Unit = {},
) : Closeable {
    override fun close() {
        runCatching { body.close() }
        release()
    }
}

fun interface HttpTransport {
    fun send(request: HttpRequest): HttpResponse
}

/** Transporte del sistema. Valida certificados como el resto de Android y no sigue redirecciones. */
object UrlConnectionTransport : HttpTransport {
    override fun send(request: HttpRequest): HttpResponse {
        val connection = URL(request.url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.instanceFollowRedirects = false
        connection.requestMethod = request.method
        request.headers.forEach(connection::setRequestProperty)
        request.body?.let { body ->
            connection.doOutput = true
            connection.outputStream.use { it.write(body) }
        }
        val status = connection.responseCode
        val headers = connection.headerFields
            .mapNotNull { (name, values) -> name?.let { it.lowercase() to values.joinToString(",") } }
            .toMap()
        val stream = if (status < 400) connection.inputStream else ByteArray(0).inputStream()
        return HttpResponse(status, headers, stream) { connection.disconnect() }
    }
}

/** Errores uniformes, límite de tamaño y de peticiones simultáneas. Los mensajes nunca incluyen la dirección. */
class HttpClient(
    /** Cómo se resuelven los nombres al validar direcciones; las pruebas lo sustituyen. */
    val resolve: Resolver = systemResolver,
    private val transport: HttpTransport = UrlConnectionTransport,
) {
    private val slots = Semaphore(MAX_CONCURRENT)

    /**
     * Abre la respuesta correcta (2xx). [redirect] valida cada salto; si es null, no se sigue ninguno
     * (obligatorio cuando la petición lleva credenciales).
     */
    fun open(request: HttpRequest, redirect: ((from: String, to: String) -> String)? = null): HttpResponse {
        var current = request
        repeat(MAX_REDIRECTS + 1) {
            val response = try {
                transport.send(current)
            } catch (e: SSLException) {
                throw SourceException(Problem.CERTIFICATE)
            } catch (e: IOException) {
                throw SourceException(Problem.UNREACHABLE)
            } catch (e: IllegalArgumentException) {
                throw SourceException(Problem.BAD_ADDRESS)
            }
            if (response.status in 200..299) return response
            response.close()
            val location = response.headers["location"]
            if (response.status in 300..399 && redirect != null && location != null) {
                val next = redirect(current.url, location)
                // Las credenciales no viajan a otro origen.
                val headers = if (UrlPolicy.sameOrigin(current.url, next)) {
                    current.headers
                } else {
                    current.headers.filterKeys {
                        !it.equals("Authorization", ignoreCase = true) && !it.equals("PRIVATE-TOKEN", ignoreCase = true)
                    }
                }
                current = HttpRequest(next, headers = headers)
            } else {
                throw SourceException(
                    when (response.status) {
                        in 300..399 -> Problem.REDIRECT
                        401 -> Problem.WRONG_CREDENTIALS
                        403 -> Problem.FORBIDDEN
                        404 -> Problem.NOT_RECOGNIZED
                        else -> Problem.SERVER_ERROR
                    },
                )
            }
        }
        throw SourceException(Problem.REDIRECT)
    }

    fun bytes(
        request: HttpRequest,
        limit: Int = MAX_DOCUMENT,
        redirect: ((String, String) -> String)? = null,
    ): ByteArray {
        slots.acquire()
        try {
            open(request, redirect).use { response ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = try {
                        response.body.read(buffer)
                    } catch (e: IOException) {
                        throw SourceException(Problem.UNREACHABLE)
                    }
                    if (read < 0) break
                    if (output.size() + read > limit) throw SourceException(Problem.TOO_LARGE)
                    output.write(buffer, 0, read)
                }
                return output.toByteArray()
            }
        } finally {
            slots.release()
        }
    }

    fun text(request: HttpRequest, redirect: ((String, String) -> String)? = null): String =
        bytes(request, redirect = redirect).decodeToString()

    fun image(request: HttpRequest, redirect: ((String, String) -> String)? = null): ByteArray {
        val data = bytes(request, MAX_IMAGE, redirect)
        if (!looksLikeImage(data)) throw SourceException(Problem.SERVER_ERROR)
        return data
    }

    companion object {
        const val MAX_DOCUMENT = 10 * 1024 * 1024
        const val MAX_IMAGE = 5 * 1024 * 1024
        const val MAX_REDIRECTS = 3
        private const val MAX_CONCURRENT = 4

        private fun looksLikeImage(data: ByteArray): Boolean {
            if (data.size < 12) return false
            val head = data.copyOf(12).map { it.toInt() and 0xff }
            val jpeg = head[0] == 0xff && head[1] == 0xd8
            val png = head[0] == 0x89 && head[1] == 0x50
            val gif = head[0] == 0x47 && head[1] == 0x49
            val webp = String(data, 8, 4, Charsets.US_ASCII) == "WEBP"
            return jpeg || png || gif || webp
        }
    }
}
