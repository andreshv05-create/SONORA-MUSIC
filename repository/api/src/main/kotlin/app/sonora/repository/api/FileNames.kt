package app.sonora.repository.api

/** Nombre válido para un archivo o carpeta en cualquier almacenamiento. */
fun safeName(text: String, max: Int = 80): String = text
    .map { if (it < ' ' || it in "\\/:*?\"<>|") ' ' else it }
    .joinToString("")
    .replace(Regex("\\s+"), " ")
    .trim()
    .take(max)
    .trim()
    .trim('.')
    .ifBlank { "sin nombre" }
