package app.sonora.repository.api

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI

/**
 * Reglas de direcciones. La que escribe el usuario puede ser de su red local (servidor personal).
 * Las que vienen *dentro* del contenido de un repositorio no pueden apuntar a la red interna
 * salvo que sean del mismo host que el repositorio (protección contra SSRF).
 */
object UrlPolicy {
    const val MORNYE_EXTENSION_REGISTRY =
        "https://raw.githubusercontent.com/mornyeapp/Mornye-Extension/main/registry.json"

    /** Dirección base de un servidor: sin consulta ni fragmento, sin barra final. */
    fun server(address: String, allowHttp: Boolean): String {
        val uri = parse(address, allowHttp)
        if (uri.rawQuery != null) throw SourceException(Problem.BAD_ADDRESS)
        return origin(uri) + uri.rawPath.orEmpty().trimEnd('/')
    }

    /** Dirección de un documento concreto: admite consulta. */
    fun document(address: String, allowHttp: Boolean): String {
        val uri = parse(address, allowHttp)
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()
        return origin(uri) + uri.rawPath.orEmpty() + query
    }

    fun sameOrigin(first: String, second: String): Boolean = runCatching {
        val a = URI(first)
        val b = URI(second)
        a.scheme.equals(b.scheme, ignoreCase = true) && a.host.equals(b.host, ignoreCase = true) &&
            port(a) == port(b)
    }.getOrDefault(false)

    /** Clave para reconocer la misma fuente escrita de formas distintas. */
    fun key(url: String): String = runCatching {
        val uri = URI(url)
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()
        uri.host.lowercase() + ":" + port(uri) + uri.rawPath.orEmpty().trimEnd('/') + query
    }.getOrDefault(url)

    /** Toma la dirección aunque se pegue con texto alrededor. */
    fun extract(text: String): String {
        val words = text.trim().split(Regex("\\s+"))
        val found = words.firstOrNull { it.startsWith("https://", true) || it.startsWith("http://", true) }
        return (found ?: text.trim()).trimEnd(',', ';').removeSurrounding("<", ">").removeSurrounding("\"")
    }

    private fun port(uri: URI): Int = if (uri.port >= 0) uri.port else if (uri.scheme.equals("http", true)) 80 else 443

    /** Resuelve [reference] contra [parent] sin consultar la red. */
    fun absolute(parent: String, reference: String): URI = runCatching {
        var base = URI(parent)
        // java.net.URI pega la ruta relativa al puerto si la base no tiene ninguna ("host:80web/").
        if (base.rawPath.isNullOrEmpty() && base.rawQuery == null) base = URI("$parent/")
        base.resolve(reference.trim())
    }.getOrNull() ?: throw SourceException(Problem.BAD_ADDRESS)

    fun child(
        parent: String,
        reference: String,
        allowHttp: Boolean,
        resolve: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() },
    ): String {
        val base = URI(parent)
        val target = absolute(parent, reference)
        val url = document(target.toString(), allowHttp)
        val child = URI(url)
        if (child.host.equals(base.host, ignoreCase = true)) return url
        // HTTP sin cifrar solo se tolera en el propio host autorizado por el usuario.
        if (child.scheme == "http") throw SourceException(Problem.HTTP_NOT_ALLOWED)
        val addresses = runCatching { resolve(child.host.removeSurrounding("[", "]")) }.getOrNull()
            ?: throw SourceException(Problem.UNREACHABLE)
        if (addresses.isEmpty() || !addresses.all(::isPublic)) throw SourceException(Problem.BLOCKED_ADDRESS)
        return url
    }

    fun isPublic(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress
        ) {
            return false
        }
        val bytes = address.address.map { it.toInt() and 0xff }
        return when (address) {
            // 0.0.0.0/8, 100.64.0.0/10 (CGNAT) y 240.0.0.0/4.
            is Inet4Address -> bytes[0] != 0 && !(bytes[0] == 100 && bytes[1] in 64..127) && bytes[0] < 240
            // fc00::/7 (direcciones locales únicas).
            is Inet6Address -> (bytes[0] and 0xfe) != 0xfc
            else -> false
        }
    }

    private fun parse(address: String, allowHttp: Boolean): URI {
        var text = address.trim()
        if (text.isEmpty() || text.length > 2048) throw SourceException(Problem.BAD_ADDRESS)
        if (!text.contains("://")) {
            if (Regex("^[a-zA-Z][a-zA-Z+.-]*:(?![0-9])").containsMatchIn(text)) {
                throw SourceException(Problem.BAD_ADDRESS)
            }
            text = "https://$text"
        }
        val uri = runCatching { URI(text) }.getOrNull() ?: throw SourceException(Problem.BAD_ADDRESS)
        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") throw SourceException(Problem.BAD_ADDRESS)
        if (uri.host == null || uri.rawUserInfo != null || uri.rawFragment != null) {
            throw SourceException(Problem.BAD_ADDRESS)
        }
        if (scheme == "http" && !allowHttp) throw SourceException(Problem.HTTP_NOT_ALLOWED)
        return uri
    }

    private fun origin(uri: URI): String {
        val port = if (uri.port >= 0) ":${uri.port}" else ""
        return "${uri.scheme.lowercase()}://${uri.host}$port"
    }
}
