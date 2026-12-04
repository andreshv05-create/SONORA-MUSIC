package app.sonora.repository.api

import java.io.Closeable
import java.io.IOException
import java.io.InputStream

/** Audio remoto ya abierto. [length] es -1 si el servidor no lo informa. */
class AudioStream(
    val url: String,
    val body: InputStream,
    val length: Long,
    private val response: HttpResponse,
) : Closeable {
    override fun close() = response.close()
}

/**
 * Abre un audio remoto desde [position]. Solo `http`/`https` (sin cifrar únicamente con permiso del repositorio),
 * valida cada redirección y rechaza páginas o errores disfrazados de música.
 */
fun HttpClient.audio(request: MediaRequest, allowHttp: Boolean, position: Long = 0, length: Long = -1): AudioStream {
    UrlPolicy.document(request.url, allowHttp)
    var final = request.url
    val headers = LinkedHashMap(request.headers)
    headers["Accept-Encoding"] = "identity"
    if (position > 0 || length > 0) {
        headers["Range"] = "bytes=$position-" + if (length > 0) (position + length - 1).toString() else ""
    }
    val response = open(HttpRequest(request.url, headers = headers)) { from, to ->
        UrlPolicy.child(from, to, allowHttp, resolve).also { final = it }
    }
    try {
        val type = response.headers["content-type"].orEmpty().substringBefore(';').trim().lowercase()
        if (type.startsWith("text/") || type.endsWith("json") || type.endsWith("xml")) {
            throw SourceException(Problem.SERVER_ERROR)
        }
        var available = response.headers["content-length"]?.toLongOrNull() ?: -1
        // El servidor ignoró Range y envía desde el principio.
        if (position > 0 && response.status != 206) {
            var pending = position
            val buffer = ByteArray(16 * 1024)
            while (pending > 0) {
                val read = response.body.read(buffer, 0, minOf(pending, buffer.size.toLong()).toInt())
                if (read < 0) throw SourceException(Problem.SERVER_ERROR)
                pending -= read
            }
            if (available >= 0) available -= position
        }
        if (length > 0) available = if (available < 0) length else minOf(available, length)
        return AudioStream(final, response.body, available, response)
    } catch (e: SourceException) {
        response.close()
        throw e
    } catch (e: IOException) {
        response.close()
        throw SourceException(Problem.UNREACHABLE)
    }
}
