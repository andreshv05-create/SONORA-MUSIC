package app.sonora.media.scanner

/** Reglas de nombres y etiquetas, sin dependencias de Android. */
object AudioFiles {
    private val audioExtensions = setOf("flac", "wav", "m4a", "mp3", "aac", "opus", "ogg")
    private val coverNames = setOf("cover", "folder", "front", "album")
    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp")

    fun extension(fileName: String): String = fileName.substringAfterLast('.', "").lowercase()

    fun isAudio(fileName: String): Boolean = !fileName.startsWith(".") && extension(fileName) in audioExtensions

    fun isCover(fileName: String): Boolean =
        extension(fileName) in imageExtensions && fileName.substringBeforeLast('.').lowercase() in coverNames

    fun titleFromFileName(fileName: String): String = fileName.substringBeforeLast('.').ifBlank { fileName }

    /** Acepta "3" y "3/12". */
    fun parseNumber(value: String?): Int? =
        value?.substringBefore('/')?.trim()?.toIntOrNull()?.takeIf { it > 0 }
}
