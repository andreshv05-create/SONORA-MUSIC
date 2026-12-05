package app.sonora.repository.files

/**
 * La única exclusión: herramientas hechas para sacar música protegida de un servicio o saltarse su DRM.
 * Se decide por lo que el contenido dice ser (nombre, descripción, categoría), nunca por la extensión del
 * archivo, el lenguaje o la sola mención de un servicio. Es una heurística: no reconoce lo que no se declara.
 */
object ContentPolicy {
    private val SERVICES = listOf(
        "spotify", "tidal", "qobuz", "deezer", "applemusic", "apple music", "amazonmusic", "amazon music",
        "amazon-music", "apple-music", "youtube", "soundcloud", "jiosaavn", "saavn", "beatport", "bandcamp",
    )
    private val ACQUIRE = Regex("""download|descarg|\brip(per|ping)?\b|\bdl\b|flac|lossless|decrypt|descifr""")
    private val TOOLS = Regex("""spotiflac|deemix|deezloader|streamrip|widevine|fairplay|(drm).{0,20}(remov|bypass|decrypt|crack)|(remov|bypass|decrypt|crack).{0,20}(drm)""")

    fun excludes(vararg declared: String): Boolean {
        val text = declared.joinToString(" ").lowercase()
        if (TOOLS.containsMatchIn(text)) return true
        // "download_url" o "downloads" de GitHub no dicen qué hace la herramienta: se juzga solo el texto descriptivo.
        return SERVICES.any { it in text } && ACQUIRE.containsMatchIn(text)
    }

    /** True si [path] es el paquete o la carpeta de alguna entrada ya excluida. */
    fun belongsTo(path: String, ids: Set<String>): Boolean = path.lowercase().split('/').any { part ->
        val name = part.substringBefore('.')
        ids.any { name == it || name.startsWith("$it-") || name.startsWith("${it}_") }
    }
}
