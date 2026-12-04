package app.sonora.repository.api

import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Guarda en [partial] los bytes originales de [request], sin convertirlos.
 *
 * Si [partial] ya tiene datos y hay [validator] (ETag o Last-Modified), pide solo lo que falta con
 * `Range` + `If-Range`; si el archivo cambió o el servidor no admite continuar, empieza de nuevo.
 *
 * [progress] recibe lo guardado, el total (-1 si no se sabe) y el validador; si devuelve false, se detiene
 * y conserva [partial]. Devuelve true solo si el archivo quedó completo.
 */
fun HttpClient.transfer(
    request: MediaRequest,
    partial: File,
    validator: String?,
    redirect: ((from: String, to: String) -> String)?,
    maxBytes: Long,
    freeSpace: () -> Long,
    /** Fuera del audio cualquier tipo de contenido es válido. */
    anyType: Boolean = false,
    progress: (bytes: Long, total: Long, validator: String?) -> Boolean,
): Boolean {
    var offset = if (validator != null) partial.length() else 0L
    fun send(from: Long): HttpResponse {
        val headers = LinkedHashMap(request.headers)
        headers["Accept-Encoding"] = "identity"
        if (from > 0) {
            headers["Range"] = "bytes=$from-"
            headers["If-Range"] = validator!!
        }
        return open(HttpRequest(request.url, headers = headers), redirect)
    }
    val response = try {
        send(offset)
    } catch (e: SourceException) {
        // Por ejemplo, 416: lo guardado ya no corresponde con el archivo del servidor.
        if (offset == 0L || e.problem != Problem.SERVER_ERROR) throw e
        offset = 0
        send(0)
    }
    response.use {
        val type = response.headers["content-type"].orEmpty().substringBefore(';').trim().lowercase()
        // Un error devuelto como página o JSON no se guarda como si fuera música.
        if (!anyType && (type.startsWith("text/") || type.endsWith("json") || type.endsWith("xml"))) {
            throw SourceException(Problem.SERVER_ERROR)
        }
        val length = response.headers["content-length"]?.toLongOrNull() ?: -1
        var total = length
        if (response.status == 206) {
            val range = CONTENT_RANGE.matchEntire(response.headers["content-range"].orEmpty().trim())
            if (offset == 0L || range == null || range.groupValues[1].toLong() != offset) {
                partial.delete()
                throw SourceException(Problem.SERVER_ERROR)
            }
            total = range.groupValues[2].toLong()
        } else {
            offset = 0
        }
        if (total > maxBytes || freeSpace() < maxOf(total - offset, 0)) throw SourceException(Problem.TOO_LARGE)
        // Solo un ETag fuerte (o la fecha) permite continuar sin mezclar dos versiones del archivo.
        val next = response.headers["etag"]?.takeUnless { it.startsWith("W/") } ?: response.headers["last-modified"]
        var bytes = offset
        if (!progress(bytes, total, next)) return false
        FileOutputStream(partial, offset > 0).use { output ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = try {
                    response.body.read(buffer)
                } catch (e: IOException) {
                    throw SourceException(Problem.UNREACHABLE)
                }
                if (read < 0) break
                bytes += read
                if (bytes > maxBytes) throw SourceException(Problem.TOO_LARGE)
                output.write(buffer, 0, read)
                if (!progress(bytes, total, next)) return false
            }
        }
        if ((bytes == 0L && total != 0L) || (total >= 0 && bytes != total)) throw SourceException(Problem.UNREACHABLE)
        return true
    }
}

private val CONTENT_RANGE = Regex("""bytes (\d+)-\d+/(\d+)""")
