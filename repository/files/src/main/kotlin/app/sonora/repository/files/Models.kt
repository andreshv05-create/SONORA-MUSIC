package app.sonora.repository.files

import org.json.JSONArray
import org.json.JSONObject

enum class SourceKind { GITHUB, GITLAB, WEB }

enum class FileStatus { AVAILABLE, QUEUED, DOWNLOADING, DONE, FAILED, EXCLUDED }

data class RemoteFile(
    /** Ruta relativa ya validada; es también la ruta con la que se guarda. */
    val path: String,
    val url: String,
    /** -1 si el origen no lo informa. */
    val size: Long = -1,
    /** SHA-1 de blob de Git (GitHub y GitLab). */
    val gitSha: String? = null,
    val sha256: String? = null,
    val status: FileStatus = FileStatus.AVAILABLE,
    val error: String? = null,
    val bytes: Long = 0,
    val validator: String? = null,
    /** El contenido se comprobó contra un hash publicado. */
    val verified: Boolean = false,
)

data class FileRepository(
    val id: String,
    val url: String,
    val kind: SourceKind,
    val name: String,
    val description: String = "",
    val author: String = "",
    val version: String = "",
    /** Origen al que se envían las credenciales, y a ningún otro. */
    val authOrigin: String = "",
    /** Cifrado; vacío sin cuenta. */
    val secret: String = "",
    val allowHttp: Boolean = false,
    val addedAt: Long = 0,
    /** Avisos del análisis (listado incompleto, entradas que fallaron...). */
    val notes: List<String> = emptyList(),
    val history: List<String> = emptyList(),
    val files: List<RemoteFile> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("url", url).put("kind", kind.name).put("name", name)
        .put("description", description).put("author", author).put("version", version)
        .put("authOrigin", authOrigin).put("secret", secret).put("allowHttp", allowHttp).put("addedAt", addedAt)
        .put("notes", JSONArray(notes)).put("history", JSONArray(history))
        .put(
            "files",
            JSONArray(
                files.map {
                    JSONObject().put("path", it.path).put("url", it.url).put("size", it.size)
                        .putOpt("gitSha", it.gitSha).putOpt("sha256", it.sha256).put("status", it.status.name)
                        .putOpt("error", it.error).put("bytes", it.bytes).putOpt("validator", it.validator)
                        .put("verified", it.verified)
                },
            ),
        )

    companion object {
        fun fromJson(json: JSONObject): FileRepository {
            fun strings(name: String) = json.getJSONArray(name).let { list -> List(list.length()) { list.getString(it) } }
            val files = json.getJSONArray("files")
            return FileRepository(
                id = json.getString("id"),
                url = json.getString("url"),
                kind = SourceKind.valueOf(json.getString("kind")),
                name = json.getString("name"),
                description = json.getString("description"),
                author = json.getString("author"),
                version = json.getString("version"),
                authOrigin = json.getString("authOrigin"),
                secret = json.getString("secret"),
                allowHttp = json.getBoolean("allowHttp"),
                addedAt = json.getLong("addedAt"),
                notes = strings("notes"),
                history = strings("history"),
                files = List(files.length()) { index ->
                    val file = files.getJSONObject(index)
                    fun text(name: String) = if (file.has(name)) file.getString(name) else null
                    RemoteFile(
                        file.getString("path"), file.getString("url"), file.getLong("size"), text("gitSha"),
                        text("sha256"), FileStatus.valueOf(file.getString("status")), text("error"),
                        file.getLong("bytes"), text("validator"), file.getBoolean("verified"),
                    )
                },
            )
        }
    }
}
