package app.sonora.repository.files

import app.sonora.repository.api.safeName
import java.io.File

/** Rutas que vienen de fuera: nunca pueden salir de la carpeta del repositorio. */
object SafePath {
    private const val MAX_DEPTH = 24

    /** Null si la ruta es absoluta, sube de nivel o no es utilizable. */
    fun clean(path: String): String? {
        val text = path.replace('\\', '/')
        if (text.isEmpty() || text.startsWith("/") || Regex("^[A-Za-z]:").containsMatchIn(text)) return null
        val parts = text.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || parts.size > MAX_DEPTH || parts.any { it == ".." || '\u0000' in it }) return null
        return parts.joinToString("/") { name(it) }
    }

    /** Como [safeName], pero conserva los puntos iniciales (`.gitignore`) y los nombres largos con su extensión. */
    private fun name(part: String): String {
        val dot = if (part.startsWith(".")) "." else ""
        val extension = part.substringAfterLast('.', "").takeIf { it.length in 1..12 && it != part.drop(1) }
        val body = part.removePrefix(dot).let { if (extension != null) it.removeSuffix(".$extension") else it }
        return dot + safeName(body, 120) + (extension?.let { ".${safeName(it, 12)}" } ?: "")
    }

    fun inside(root: File, path: String): File? {
        val target = File(root, clean(path) ?: return null)
        return target.takeIf { it.canonicalPath.startsWith(root.canonicalPath + File.separator) }
    }
}
