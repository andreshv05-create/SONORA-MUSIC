package app.sonora.repository.files

import app.sonora.repository.api.HttpClient
import app.sonora.repository.api.HttpRequest
import app.sonora.repository.api.Problem
import app.sonora.repository.api.SourceException
import app.sonora.repository.api.UrlPolicy
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URLEncoder
import java.util.Base64
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/** Credenciales según el origen. [token] puede ser `usuario:contraseña` en direcciones normales. */
fun authHeaders(kind: SourceKind, token: String): Map<String, String> = when {
    token.isEmpty() -> emptyMap()
    kind == SourceKind.GITLAB -> mapOf("PRIVATE-TOKEN" to token)
    kind == SourceKind.WEB && ':' in token ->
        mapOf("Authorization" to "Basic " + Base64.getEncoder().encodeToString(token.toByteArray()))
    else -> mapOf("Authorization" to "Bearer $token")
}

/**
 * Averigua qué archivos ofrece una dirección. No descarga ni ejecuta su contenido.
 * GitHub y GitLab usan su API REST documentada; lo demás se lee como JSON, página HTML o archivo suelto.
 */
class RepositoryAnalyzer(
    private val http: HttpClient,
    private val githubApi: String = "https://api.github.com",
    private val githubRaw: String = "https://raw.githubusercontent.com",
) {
    fun analyze(address: String, token: String, allowHttp: Boolean): FileRepository {
        val url = UrlPolicy.document(UrlPolicy.extract(address), allowHttp)
        val uri = URI(url)
        val host = uri.host.lowercase().removePrefix("www.")
        val parts = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
        val repository = when {
            host == "github.com" && parts.size >= 2 -> github(url, parts, token)
            (host == "gitlab.com" || host.startsWith("gitlab.")) && parts.size >= 2 -> gitlab(url, uri, parts, token, allowHttp)
            else -> web(url, token, allowHttp)
        }
        if (repository.files.isEmpty()) throw SourceException(Problem.NOT_RECOGNIZED)
        return repository.copy(allowHttp = allowHttp)
    }

    // ---- GitHub ----

    private fun github(url: String, parts: List<String>, token: String): FileRepository {
        val owner = parts[0]
        val name = parts[1].removeSuffix(".git")
        val headers = authHeaders(SourceKind.GITHUB, token) +
            mapOf("Accept" to "application/vnd.github+json", "User-Agent" to "SONORA")
        val base = "$githubApi/repos/${segment(owner)}/${segment(name)}"
        val info = json(base, headers)
        // /tree/<rama>/<carpeta> y /blob/<rama>/<archivo>. Las ramas con "/" no se distinguen de carpetas.
        val view = parts.getOrNull(2)?.takeIf { it == "tree" || it == "blob" }
        val ref = (if (view != null) parts.getOrNull(3) else null) ?: info.optString("default_branch", "main")
        val prefix = if (view != null) parts.drop(4).joinToString("/") else ""
        val topics = info.optJSONArray("topics")?.let { list -> List(list.length()) { list.optString(it) } }.orEmpty()
        val excluded = ContentPolicy.excludes(name, info.clean("description"), topics.joinToString(" "))
        val notes = ArrayList<String>()
        val entries = ArrayList<JSONObject>()
        val first = json("$base/git/trees/${segment(ref)}?recursive=1", headers)
        if (first.optBoolean("truncated")) {
            crawlTree(base, headers, ref, "", entries, notes, IntArray(1))
        } else {
            first.getJSONArray("tree").objects().forEach(entries::add)
        }
        // Si el repositorio trae un registro, lo que cada entrada declara vale también para sus archivos.
        val flagged = entries.filter { it.optString("type") == "blob" && isRegistry(it.getString("path")) }
            .take(MAX_REGISTRIES).flatMapTo(HashSet()) { entry ->
                val accept = headers + ("Accept" to "application/vnd.github.raw+json")
                excludedIds("$base/git/blobs/${entry.getString("sha")}", accept)
            }
        val files = entries.filter { it.optString("type") == "blob" }.mapNotNull { entry ->
            val path = entry.getString("path")
            if (view == "blob" && path != prefix) return@mapNotNull null
            if (view == "tree" && prefix.isNotEmpty() && !path.startsWith("$prefix/")) return@mapNotNull null
            val sha = entry.getString("sha")
            // Con cuenta se usa la API (sirve para privados); sin cuenta, el servidor de archivos sin límite por hora.
            val raw = if (token.isEmpty()) {
                "$githubRaw/${segment(owner)}/${segment(name)}/${segment(ref)}/${path(path)}"
            } else {
                "$base/git/blobs/$sha"
            }
            file(path, raw, entry.optLong("size", -1), sha, excluded || ContentPolicy.belongsTo(path, flagged))
        }
        return FileRepository(
            id = "", url = url, kind = SourceKind.GITHUB, name = "$owner/$name",
            description = info.clean("description"), author = owner, version = ref,
            authOrigin = githubApi, notes = notes + exclusionNote(files), files = files.take(MAX_FILES),
        )
    }

    /** Cuando GitHub recorta el árbol completo, se recorre carpeta por carpeta. */
    private fun crawlTree(
        base: String,
        headers: Map<String, String>,
        sha: String,
        prefix: String,
        into: MutableList<JSONObject>,
        notes: MutableList<String>,
        requests: IntArray,
    ) {
        if (requests[0]++ >= MAX_FOLDERS || into.size >= MAX_FILES) {
            if (INCOMPLETE !in notes) notes += INCOMPLETE
            return
        }
        val tree = try {
            json("$base/git/trees/${segment(sha)}", headers).getJSONArray("tree")
        } catch (e: SourceException) {
            if (prefix.isEmpty()) throw e
            notes += "No se pudo leer la carpeta $prefix"
            return
        }
        tree.objects().forEach { entry ->
            val path = if (prefix.isEmpty()) entry.getString("path") else "$prefix/${entry.getString("path")}"
            if (entry.optString("type") == "tree") {
                crawlTree(base, headers, entry.getString("sha"), path, into, notes, requests)
            } else {
                into += JSONObject(entry.toString()).put("path", path)
            }
        }
    }

    // ---- GitLab ----

    private fun gitlab(url: String, uri: URI, parts: List<String>, token: String, allowHttp: Boolean): FileRepository {
        val origin = "${uri.scheme}://${uri.authority}"
        val marker = parts.indexOf("-")
        val project = (if (marker > 0) parts.take(marker) else parts).joinToString("/").removeSuffix(".git")
        val headers = authHeaders(SourceKind.GITLAB, token)
        val base = "$origin/api/v4/projects/${segment(project)}"
        val info = json(base, headers)
        val ref = (if (marker > 0) parts.getOrNull(marker + 2) else null) ?: info.optString("default_branch", "main")
        val topics = info.optJSONArray("topics")?.let { list -> List(list.length()) { list.optString(it) } }.orEmpty()
        val excluded = ContentPolicy.excludes(project.substringAfterLast('/'), info.clean("description"), topics.joinToString(" "))
        val notes = ArrayList<String>()
        val files = ArrayList<RemoteFile>()
        var next: String? = "$base/repository/tree?recursive=true&per_page=100&pagination=keyset&ref=${segment(ref)}"
        var pages = 0
        while (next != null) {
            if (pages++ >= MAX_FOLDERS || files.size >= MAX_FILES) {
                notes += INCOMPLETE
                break
            }
            val response = http.open(HttpRequest(next, headers = headers))
            val (text, link) = response.use { read(it.body) to it.headers["link"].orEmpty() }
            val list = parse(text) as? JSONArray ?: throw SourceException(Problem.NOT_RECOGNIZED)
            list.objects().filter { it.optString("type") == "blob" }.forEach { entry ->
                val sha = entry.getString("id")
                file(entry.getString("path"), "$base/repository/blobs/$sha/raw", -1, sha, excluded)?.let(files::add)
            }
            next = Regex("""<([^>]+)>;\s*rel="next"""").find(link)?.groupValues?.get(1)
                ?.takeIf { UrlPolicy.sameOrigin(it, origin) }
        }
        val flagged = files.filter { isRegistry(it.path) }.take(MAX_REGISTRIES)
            .flatMapTo(HashSet()) { excludedIds(it.url, headers) }
        files.replaceAll {
            if (ContentPolicy.belongsTo(it.path, flagged)) it.copy(status = FileStatus.EXCLUDED) else it
        }
        return FileRepository(
            id = "", url = url, kind = SourceKind.GITLAB, name = info.optString("path_with_namespace", project),
            description = info.clean("description"), author = project.substringBeforeLast('/'), version = ref,
            authOrigin = origin, notes = notes + exclusionNote(files), files = files,
        )
    }

    // ---- cualquier otra dirección ----

    private fun web(url: String, token: String, allowHttp: Boolean): FileRepository {
        var final = url
        val response = http.open(HttpRequest(url, headers = authHeaders(SourceKind.WEB, token))) { from, to ->
            UrlPolicy.child(from, to, allowHttp, http.resolve).also { final = it }
        }
        var name = URI(final).path.orEmpty().trimEnd('/').substringAfterLast('/').ifEmpty { URI(final).host }
        val (type, size, text) = response.use {
            val type = it.headers["content-type"].orEmpty().substringBefore(';').trim().lowercase()
            val size = it.headers["content-length"]?.toLongOrNull() ?: -1
            val document = type.endsWith("json") || type == "text/html" ||
                name.endsWith(".json", true)
            Triple(type, size, if (document && size <= MAX_DOCUMENT) read(it.body) else null)
        }
        val found = LinkedHashMap<String, RemoteFile>()
        val notes = ArrayList<String>()
        var description = ""
        var author = ""
        var version = ""
        var title = name

        /** [folder] false: se guarda solo con el nombre del archivo. */
        fun add(reference: String, excluded: Boolean, sha256: String? = null, size: Long = -1) {
            if (found.size >= MAX_FILES) return
            val address = try {
                UrlPolicy.child(final, reference, allowHttp, http.resolve)
            } catch (e: SourceException) {
                notes += "Dirección no permitida: ${reference.take(80)}"
                return
            }
            val folder = URI(final).path.orEmpty().substringBeforeLast('/') + "/"
            val target = URI(address)
            val relative = if (UrlPolicy.sameOrigin(address, final) && target.path.startsWith(folder)) {
                target.path.removePrefix(folder)
            } else {
                target.host + target.path
            }
            val path = relative.trimEnd('/').ifEmpty { return }
            val file = file(path, address, size, null, excluded)?.copy(sha256 = sha256) ?: return
            val previous = found[address]
            // Si alguna mención la excluye, queda excluida.
            if (previous == null || excluded) found[address] = file
        }

        val document = text?.let(::parse)
        when {
            document is JSONObject || document is JSONArray -> {
                val root = document as? JSONObject
                title = root?.clean("name")?.ifEmpty { null } ?: name
                description = root?.clean("description").orEmpty()
                author = root?.clean("author").orEmpty()
                version = root?.clean("version").orEmpty()
                val excluded = ContentPolicy.excludes(title, description)
                val manifestFile = if (name.endsWith(".json", true)) name else "$name.json"
                file(manifestFile, final, size, null, excluded)?.let { found[final] = it }
                walk(document, excluded, 0, ::add)
            }
            type == "text/html" && text != null -> {
                title = Regex("<title[^>]*>([^<]{1,120})", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.trim() ?: name
                val excluded = ContentPolicy.excludes(title)
                Regex("""(?:href|src)\s*=\s*["']([^"'#]+)["']""", RegexOption.IGNORE_CASE).findAll(text)
                    .map { it.groupValues[1].replace("&amp;", "&") }
                    // Solo archivos (con extensión) del mismo servidor; no se recorren otras páginas.
                    .filter { looksLikeFile(it) }
                    .filter { UrlPolicy.sameOrigin(runCatching { UrlPolicy.absolute(final, it).toString() }.getOrDefault(""), final) }
                    .forEach { add(it, excluded || ContentPolicy.excludes(it)) }
                if (found.isEmpty()) throw SourceException(Problem.NOT_RECOGNIZED)
            }
            else -> {
                val saved = if (name == URI(final).host) "archivo" else name
                file(saved, final, size, null, ContentPolicy.excludes(saved))?.let { found[final] = it }
            }
        }
        // Dos direcciones distintas no se guardan en la misma ruta.
        val used = HashSet<String>()
        val files = found.values.map { file ->
            var path = file.path
            var copy = 2
            while (!used.add(path.lowercase())) path = "${copy++}-${file.path.substringAfterLast('/')}"
            file.copy(path = path)
        }
        val origin = URI(url).let { "${it.scheme}://${it.authority}" }
        return FileRepository(
            id = "", url = url, kind = SourceKind.WEB, name = title.take(80), description = description.take(300),
            author = author.take(80), version = version.take(40), authOrigin = origin,
            notes = notes.take(10) + exclusionNote(files), files = files,
        )
    }

    /** Recorre un JSON de forma desconocida y recoge lo que parece un archivo. */
    private fun walk(node: Any?, excluded: Boolean, depth: Int, add: (String, Boolean, String?, Long) -> Unit) {
        if (depth > 8) return
        when (node) {
            is JSONObject -> {
                // Cada entrada (una extensión, un paquete) se juzga por lo que declara de sí misma.
                val own = excluded || ContentPolicy.excludes(
                    node.clean("id"), node.clean("name"), node.clean("display_name"), node.clean("displayName"),
                    node.clean("description"), node.clean("category"), node.optJSONArray("tags")?.toString().orEmpty(),
                )
                val sha = node.clean("sha256").takeIf { it.length == 64 }
                node.keys().forEach { key ->
                    val value = node.get(key)
                    if (value is String) {
                        // Lo que un manifiesto declara como descarga se toma tenga la extensión que tenga.
                        val declared = key.lowercase() in setOf("download_url", "downloadurl", "file")
                        val direct = declared && value.startsWith("http") && value.none { it.isWhitespace() }
                        if (direct || looksLikeFile(value)) {
                            val main = declared || key.lowercase() in setOf("url", "path")
                            add(value, own, sha.takeIf { main }, if (main) node.optLong("size", -1) else -1)
                        }
                    } else {
                        walk(value, own, depth + 1, add)
                    }
                }
            }
            is JSONArray -> for (index in 0 until node.length()) {
                val value = node.get(index)
                if (value is String) {
                    if (looksLikeFile(value)) add(value, excluded, null, -1)
                } else {
                    walk(value, excluded, depth + 1, add)
                }
            }
        }
    }

    private fun looksLikeFile(value: String): Boolean {
        if (value.length > 2000 || value.any { it.isWhitespace() }) return false
        val web = value.startsWith("http://") || value.startsWith("https://")
        if (!web && (':' in value || value.startsWith("//"))) return false
        val path = value.substringBefore('?').substringBefore('#')
        val last = path.substringAfterLast('/')
        // "1.2.0" o "org.ejemplo" no son archivos: sin barra se exige una extensión conocida.
        val extension = last.substringAfterLast('.', "").lowercase()
        if (extension.isEmpty() || extension.length > 12 || extension.all { it.isDigit() }) return false
        return if (web) path.substringAfter("://").contains('/') else '/' in path || extension in COMMON
    }

    // ---- utilidades ----

    private fun isRegistry(path: String) = path.substringAfterLast('/').equals("registry.json", ignoreCase = true)

    /** Si el registro no se puede leer, falla el análisis: sin él no se sabe qué hay que excluir. */
    private fun excludedIds(url: String, headers: Map<String, String>): Set<String> {
        val found = HashSet<String>()
        fun visit(node: Any?, depth: Int) {
            if (depth > 4) return
            if (node is JSONArray) node.objects().forEach { visit(it, depth + 1) }
            if (node !is JSONObject) return
            val declared = arrayOf(
                node.clean("id"), node.clean("name"), node.clean("display_name"), node.clean("description"),
                node.clean("category"), node.optJSONArray("tags")?.toString().orEmpty(),
            )
            if (ContentPolicy.excludes(*declared)) {
                listOf(node.clean("id"), node.clean("name")).filter { it.length > 2 }.forEach { found += it.lowercase() }
            }
            node.keys().forEach { visit(node.opt(it), depth + 1) }
        }
        visit(parse(http.bytes(HttpRequest(url, headers = headers)).decodeToString()), 0)
        return found
    }

    private fun file(path: String, url: String, size: Long, sha: String?, excluded: Boolean): RemoteFile? {
        val clean = SafePath.clean(path) ?: return null
        return RemoteFile(clean, url, size, gitSha = sha, status = if (excluded) FileStatus.EXCLUDED else FileStatus.AVAILABLE)
    }

    private fun exclusionNote(files: List<RemoteFile>): List<String> {
        val count = files.count { it.status == FileStatus.EXCLUDED }
        return if (count == 0) {
            emptyList()
        } else {
            listOf("$count archivos excluidos: se presentan como herramientas para sacar música protegida o saltarse DRM")
        }
    }

    private fun json(url: String, headers: Map<String, String>): JSONObject =
        parse(http.bytes(HttpRequest(url, headers = headers)).decodeToString()) as? JSONObject
            ?: throw SourceException(Problem.NOT_RECOGNIZED)

    private fun parse(text: String): Any? = try {
        JSONTokener(text.removePrefix("﻿")).nextValue()
    } catch (e: JSONException) {
        null
    }

    private fun read(input: java.io.InputStream): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > MAX_DOCUMENT) throw SourceException(Problem.TOO_LARGE)
            output.write(buffer, 0, count)
        }
        return output.toByteArray().decodeToString()
    }

    private fun JSONObject.clean(name: String): String = (opt(name) as? String)?.trim()?.take(500).orEmpty()

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

    private fun segment(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    private fun path(text: String) = text.split('/').joinToString("/") { segment(it) }

    companion object {
        const val MAX_FILES = 5_000
        private const val MAX_FOLDERS = 200
        private const val MAX_REGISTRIES = 5
        private const val MAX_DOCUMENT = 10 * 1024 * 1024
        private const val INCOMPLETE = "El listado está incompleto: el repositorio es demasiado grande"
        private val COMMON = setOf(
            "json", "js", "mjs", "ts", "py", "kt", "kts", "java", "zip", "gz", "tar", "7z", "rar", "apk", "jar", "dex",
            "so", "png", "jpg", "jpeg", "webp", "gif", "svg", "md", "txt", "xml", "yml", "yaml", "toml", "csv",
            "pdf", "mp3", "flac", "wav", "ogg", "opus", "m4a", "aac", "m3u", "m3u8", "xspf", "bin", "dat",
        )
    }
}
