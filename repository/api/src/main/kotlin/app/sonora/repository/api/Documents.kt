package app.sonora.repository.api

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.security.MessageDigest

/** Respuesta ya descargada que se usa para reconocer el formato. */
class Probe(
    /** Dirección final, después de las redirecciones. */
    val url: String,
    /** En minúsculas y sin parámetros. */
    val contentType: String,
    val text: String,
)

typealias Resolver = (String) -> List<InetAddress>

val systemResolver: Resolver = { InetAddress.getAllByName(it).toList() }

object Documents {
    private const val ACCEPT = "application/feed+json, application/json, application/xspf+xml, " +
        "application/rss+xml, audio/x-mpegurl, text/html;q=0.8, */*;q=0.5"

    /** Credenciales de un documento protegido: solo para el mismo origen que configuró el usuario. */
    fun authHeaders(config: SourceConfig, url: String): Map<String, String> {
        if (config.secret.isEmpty() || !UrlPolicy.sameOrigin(config.url, url)) return emptyMap()
        return when (config.auth) {
            AuthMethod.NONE -> emptyMap()
            AuthMethod.API_KEY -> mapOf("Authorization" to "Bearer " + config.secret.filter { it > ' ' })
            AuthMethod.PASSWORD -> mapOf(
                "Authorization" to "Basic " +
                    java.util.Base64.getEncoder().encodeToString("${config.username}:${config.secret}".toByteArray()),
            )
        }
    }

    /** True si no es texto: no tiene sentido descargarlo para analizarlo. */
    fun isBinary(contentType: String): Boolean =
        (contentType.startsWith("audio/") && !contentType.contains("mpegurl") && !contentType.contains("scpls")) ||
            contentType.startsWith("video/") || contentType.startsWith("image/") ||
            contentType == "application/zip" || contentType == "application/vnd.android.package-archive"

    /** Descarga un documento validando cada redirección. */
    fun fetch(
        http: HttpClient,
        url: String,
        allowHttp: Boolean,
        headers: Map<String, String> = emptyMap(),
        resolve: Resolver = systemResolver,
    ): Probe {
        var final = url
        val response = http.open(HttpRequest(url, headers = headers + ("Accept" to ACCEPT))) { from, to ->
            UrlPolicy.child(from, to, allowHttp, resolve).also { final = it }
        }
        response.use {
            val type = it.headers["content-type"].orEmpty().substringBefore(';').trim().lowercase()
            if (isBinary(type)) return Probe(final, type, "")
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            try {
                while (true) {
                    val read = it.body.read(buffer)
                    if (read < 0) break
                    if (output.size() + read > HttpClient.MAX_DOCUMENT) throw SourceException(Problem.TOO_LARGE)
                    output.write(buffer, 0, read)
                }
            } catch (e: SourceException) {
                throw e
            } catch (e: IOException) {
                throw SourceException(Problem.UNREACHABLE)
            }
            return Probe(final, type, output.toByteArray().decodeToString().removePrefix("\uFEFF"))
        }
    }

    fun stableId(value: String): String =
        MessageDigest.getInstance("SHA-1").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    fun audioFormat(mime: String, url: String): String {
        val extension = url.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "").lowercase()
        if (extension in AUDIO) return extension
        return when (val subtype = mime.substringAfter('/', "").substringBefore(';')) {
            "mpeg" -> "mp3"
            "mp4" -> "m4a"
            "x-flac" -> "flac"
            "x-wav" -> "wav"
            else -> subtype.take(8)
        }
    }

    val AUDIO = setOf("flac", "wav", "mp3", "m4a", "aac", "opus", "ogg")
}

/**
 * Base común de las fuentes que son un documento: descarga con las credenciales del usuario,
 * valida las direcciones que vienen dentro y arma la petición de audio.
 */
open class DocumentContext(
    protected val config: SourceConfig,
    protected val http: HttpClient,
    private val resolve: Resolver = systemResolver,
) {
    // Evita resolver el mismo host miles de veces.
    private val hosts = HashMap<String, List<InetAddress>>()

    private val cachedResolve: Resolver = { host -> hosts.getOrPut(host) { resolve(host) } }

    protected fun document(url: String): Probe =
        Documents.fetch(http, url, config.allowHttp, Documents.authHeaders(config, url), cachedResolve)

    /** Lanza [SourceException] si la dirección de dentro del documento no está permitida. */
    protected fun checked(parent: String, reference: String): String =
        UrlPolicy.child(parent, reference, config.allowHttp, cachedResolve)

    /** Null en vez de error: una dirección no permitida descarta solo ese dato. */
    protected fun safe(parent: String, reference: String?): String? = if (reference.isNullOrBlank()) {
        null
    } else {
        try {
            checked(parent, reference)
        } catch (e: SourceException) {
            null
        }
    }

    protected fun media(url: String?): MediaRequest {
        val target = checked(config.url, url ?: throw SourceException(Problem.NOT_RECOGNIZED))
        return MediaRequest(target, Documents.authHeaders(config, target))
    }

    protected fun picture(url: String): ByteArray =
        http.image(HttpRequest(checked(config.url, url), headers = Documents.authHeaders(config, url))) { from, to ->
            checked(from, to)
        }
}
