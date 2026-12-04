package app.sonora.repository.files

import app.sonora.repository.api.HttpClient
import app.sonora.repository.api.MediaRequest
import app.sonora.repository.api.Problem
import app.sonora.repository.api.SourceException
import app.sonora.repository.api.UrlPolicy
import app.sonora.repository.api.transfer
import java.io.File
import java.security.MessageDigest

class HashMismatch : Exception()

/** Descarga un archivo tal cual: no lo abre, no lo ejecuta y no filtra por tipo. */
class FileDownloader(private val http: HttpClient) {
    /**
     * Devuelve null si [progress] pidió parar (lo guardado queda para continuar). El archivo final solo
     * aparece si está completo y coincide con el hash publicado, cuando lo hay.
     */
    fun download(
        repository: FileRepository,
        file: RemoteFile,
        root: File,
        token: String,
        progress: (bytes: Long, validator: String?) -> Boolean,
    ): RemoteFile? {
        if (file.status == FileStatus.EXCLUDED) throw SourceException(Problem.FORBIDDEN)
        val target = SafePath.inside(root, file.path) ?: throw SourceException(Problem.BAD_ADDRESS)
        target.parentFile!!.mkdirs()
        val partial = File(target.path + ".part")
        val origin = repository.authOrigin
        // Los archivos pueden vivir en otro servidor: se validan y no reciben credenciales.
        val trusted = UrlPolicy.sameOrigin(file.url, origin)
        val url = if (trusted) {
            file.url
        } else {
            UrlPolicy.child(repository.url, file.url, repository.allowHttp, http.resolve)
        }
        val headers = LinkedHashMap<String, String>()
        if (trusted) headers.putAll(authHeaders(repository.kind, token))
        if (repository.kind == SourceKind.GITHUB) {
            headers["User-Agent"] = "SONORA"
            if (trusted) headers["Accept"] = "application/vnd.github.raw+json"
        }
        val complete = http.transfer(
            MediaRequest(url, headers), partial, file.validator,
            { from, to -> UrlPolicy.child(from, to, repository.allowHttp, http.resolve) },
            MAX_FILE, { root.usableSpace - SPARE }, anyType = true,
        ) { bytes, _, validator -> progress(bytes, validator) }
        if (!complete) return null
        val verified = verify(partial, file)
        target.delete()
        if (!partial.renameTo(target)) throw SourceException(Problem.SERVER_ERROR)
        return file.copy(
            status = FileStatus.DONE, bytes = target.length(), size = target.length(), error = null,
            validator = null, verified = verified,
        )
    }

    private fun verify(content: File, file: RemoteFile): Boolean {
        val sha256 = file.sha256
        val git = file.gitSha?.takeIf { it.length == 40 }
        val matches = when {
            sha256 != null -> digest(content, "SHA-256", null).equals(sha256, ignoreCase = true)
            git != null -> digest(content, "SHA-1", "blob ${content.length()}\u0000").equals(git, ignoreCase = true)
            else -> return false
        }
        if (!matches) {
            content.delete()
            throw HashMismatch()
        }
        return true
    }

    private fun digest(file: File, algorithm: String, header: String?): String {
        val digest = MessageDigest.getInstance(algorithm)
        header?.let { digest.update(it.toByteArray()) }
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val MAX_FILE = 2L * 1024 * 1024 * 1024
        const val SPARE = 200L * 1024 * 1024

        private val EXECUTABLE = setOf("apk", "aab", "jar", "dex", "so", "exe", "dll", "msi", "sh", "bat", "cmd", "ps1", "js", "py")

        /** Solo informa: el archivo se guarda igual y SONORA nunca lo ejecuta. */
        fun hasCode(path: String): Boolean = path.substringAfterLast('.', "").lowercase() in EXECUTABLE
    }
}
