package app.sonora.repository.api

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import org.json.JSONException
import org.json.JSONObject

/** Invitación para compartir un repositorio. Por diseño no transporta usuario ni contraseña. */
data class Invite(val url: String, val name: String, val owner: String, val type: String = "") {
    fun toLink(): String = "sonora://invite?url=${encode(url)}&name=${encode(name)}&owner=${encode(owner)}" +
        if (type.isEmpty()) "" else "&type=${encode(type)}"

    companion object {
        fun parse(text: String): Invite? {
            val link = text.split(Regex("\\s+")).firstOrNull { it.startsWith("sonora://invite?") } ?: return null
            return runCatching {
                val values = URI(link).rawQuery.split('&').associate {
                    it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
                }
                val url = values.getValue("url")
                // HTTP sigue exigiendo el permiso explícito del usuario al probar.
                require(url.startsWith("https://") || url.startsWith("http://"))
                UrlPolicy.document(url, allowHttp = true)
                Invite(url, values["name"].orEmpty().take(80), values["owner"].orEmpty().take(80), values["type"].orEmpty().take(20))
            }.getOrNull()
        }

        private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
    }
}

data class ImportedRepository(
    val url: String,
    val type: String,
    val name: String,
    val owner: String,
    val description: String,
    val priority: Int,
)

/**
 * Archivo de configuración `{"sonora_repositories":1,"repositories":[...]}`.
 * Se ignoran a propósito contraseñas, claves y el permiso de HTTP: los pone el usuario.
 */
object ConfigImport {
    const val MAX_BYTES = 256 * 1024
    private const val MAX_ENTRIES = 200

    /**
     * Índice descargado de internet: además de [parse], descarta las entradas que apunten a la red interna
     * o usen `http` en otro servidor.
     */
    fun remote(text: String, base: String, allowHttp: Boolean, resolve: Resolver): List<ImportedRepository> =
        parse(text).filter { runCatching { UrlPolicy.child(base, it.url, allowHttp, resolve) }.isSuccess }

    /** Exportación. Por diseño no incluye usuarios, contraseñas, claves ni el permiso de HTTP. */
    fun write(entries: List<ImportedRepository>): String {
        val list = org.json.JSONArray()
        entries.take(MAX_ENTRIES).forEach { entry ->
            list.put(
                JSONObject().put("url", entry.url).put("type", entry.type).put("name", entry.name)
                    .put("owner", entry.owner).put("description", entry.description).put("priority", entry.priority),
            )
        }
        return JSONObject().put("sonora_repositories", 1).put("repositories", list).toString(2)
    }

    fun parse(text: String): List<ImportedRepository> {
        if (text.length > MAX_BYTES) throw SourceException(Problem.TOO_LARGE)
        val entries = try {
            val root = JSONObject(text)
            if (root.optInt("sonora_repositories") != 1) throw SourceException(Problem.NOT_RECOGNIZED)
            root.getJSONArray("repositories")
        } catch (e: JSONException) {
            throw SourceException(Problem.NOT_RECOGNIZED)
        }
        if (entries.length() > MAX_ENTRIES) throw SourceException(Problem.TOO_LARGE)
        return (0 until entries.length()).mapNotNull { index ->
            val entry = entries.optJSONObject(index) ?: return@mapNotNull null
            val url = runCatching { UrlPolicy.document(entry.optString("url"), allowHttp = true) }.getOrNull()
                ?: return@mapNotNull null
            ImportedRepository(
                url = url,
                type = entry.optString("type").take(20),
                name = entry.optString("name").take(80).ifBlank { url },
                owner = entry.optString("owner").take(80),
                description = entry.optString("description").take(300),
                priority = entry.optInt("priority", 5).coerceIn(1, 9),
            )
        }
    }
}
