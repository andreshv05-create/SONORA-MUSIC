package app.sonora.repository.api

import java.net.URI
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** Por qué una dirección no sirve como repositorio. */
enum class Rejection {
    PROBLEM, WEB_PAGE, EXTENSIONS, UNKNOWN_JSON, UNKNOWN_FORMAT, BINARY_FILE, HLS_STREAM, NO_AUDIO, AUDIO_UNAVAILABLE, COMMERCIAL_SERVICE,
}

sealed interface Analysis {
    /** Lista para mostrar la vista previa y agregarla. */
    class Found(
        val factory: ProviderFactory,
        /** Dirección normalizada que se guardará. */
        val url: String,
        val auth: AuthMethod,
        val info: SourceInfo,
        val capabilities: Set<Capability>,
        /** Canciones de la primera página. */
        val tracks: List<RemoteTrack>,
        /** True si [tracks] es todo el catálogo. */
        val complete: Boolean,
    ) : Analysis

    /** Índice con varios repositorios. */
    class Index(
        val factory: ProviderFactory,
        val url: String,
        val auth: AuthMethod,
        val entries: List<ImportedRepository>,
    ) : Analysis

    data class NeedsAuth(val methods: List<AuthMethod>, val wrong: Boolean) : Analysis

    data class Rejected(val reason: Rejection, val problem: Problem? = null) : Analysis

    data class Duplicate(val name: String) : Analysis

    /** Lo compatible está en otro servidor: no se usa (ni se envían credenciales) sin que el usuario lo acepte. */
    data class Moved(val url: String) : Analysis
}

/**
 * Identifica qué hay en una dirección sin fiarse de la extensión: mira la respuesta, su Content-Type
 * y su estructura; si no es un documento conocido, pregunta a los protocolos de servidor.
 * No prueba rutas inventadas: solo las que define cada protocolo.
 */
class Analyzer(
    private val registry: ProviderRegistry,
    private val http: HttpClient,
    private val resolve: Resolver = http.resolve,
) {
    /** [config] trae la dirección tal como la escribió el usuario. [type] vacío = automático. */
    fun analyze(config: SourceConfig, type: String = ""): Analysis = try {
        val address = UrlPolicy.document(UrlPolicy.extract(config.url), config.allowHttp)
        if (type.isEmpty()) {
            automatic(config, address)
        } else {
            val factory = registry.factory(type) ?: throw SourceException(Problem.NOT_RECOGNIZED)
            open(factory, config, factory.normalize(address, config.allowHttp))
        }
    } catch (e: SourceException) {
        Analysis.Rejected(Rejection.PROBLEM, e.problem)
    }

    private fun automatic(config: SourceConfig, address: String): Analysis {
        val typed = config.copy(url = address)
        var probe: Probe? = null
        var failure: SourceException? = null
        try {
            // Primero sin credenciales; solo se envían si la dirección las pide.
            probe = try {
                Documents.fetch(http, address, config.allowHttp, resolve = resolve)
            } catch (e: SourceException) {
                val headers = Documents.authHeaders(typed, address)
                if (e.problem != Problem.WRONG_CREDENTIALS || headers.isEmpty()) throw e
                Documents.fetch(http, address, config.allowHttp, headers, resolve)
            }
        } catch (e: SourceException) {
            // Estos fallos no se arreglan probando otra cosa.
            if (e.problem in FATAL) throw e
            failure = e
        }

        probe?.let { found ->
            recognized(found)?.let {
                if (config.auth != AuthMethod.NONE && !UrlPolicy.sameOrigin(address, found.url)) {
                    return Analysis.Moved(found.url)
                }
                return open(it, config, address)
            }
            alternate(found)?.let { link ->
                val linked = runCatching { Documents.fetch(http, link, config.allowHttp, resolve = resolve) }.getOrNull()
                val factory = linked?.let { recognized(it) }
                if (factory != null) {
                    return if (UrlPolicy.sameOrigin(address, link)) open(factory, config, link) else Analysis.Moved(link)
                }
            }
            // Un registro de extensiones no es música: no hace falta preguntar a ningún servidor.
            if (classify(found) == Rejection.EXTENSIONS) return Analysis.Rejected(Rejection.EXTENSIONS)
        }

        // Protocolos de servidor, en la dirección escrita y en la del servidor al que redirige.
        val candidates = listOfNotNull(address, probe?.let { rebase(address, it.url) }).distinct()
        for (factory in registry.factories.filter { !it.isDocument }) {
            for (candidate in candidates) {
                val url = runCatching { factory.normalize(candidate, config.allowHttp) }.getOrNull() ?: continue
                if (runCatching { factory.detect(url, http) }.getOrDefault(false)) {
                    return if (UrlPolicy.sameOrigin(address, url)) open(factory, config, url) else Analysis.Moved(url)
                }
            }
        }

        // Último recurso: deducir la estructura de lo que respondió.
        probe?.let { found ->
            recognized(found, guess = true)?.let {
                if (CommercialServices.matches(found.url) || CommercialServices.matches(address)) {
                    return Analysis.Rejected(Rejection.COMMERCIAL_SERVICE)
                }
                if (config.auth != AuthMethod.NONE && !UrlPolicy.sameOrigin(address, found.url)) {
                    return Analysis.Moved(found.url)
                }
                return open(it, config, address)
            }
        }

        failure?.let {
            if (it.problem == Problem.WRONG_CREDENTIALS) {
                return Analysis.NeedsAuth(
                    listOf(AuthMethod.PASSWORD, AuthMethod.API_KEY),
                    wrong = config.auth != AuthMethod.NONE,
                )
            }
            throw it
        }
        return Analysis.Rejected(classify(probe!!))
    }

    private fun recognized(probe: Probe, guess: Boolean = false): ProviderFactory? = registry.factories
        .filter { it.isDocument && it.isGuess == guess }
        .firstOrNull { factory -> runCatching { factory.recognizes(probe) }.getOrDefault(false) }

    private fun open(factory: ProviderFactory, config: SourceConfig, url: String): Analysis {
        val methods = factory.authMethods
        val auth = if (config.auth in methods) config.auth else methods.first()
        val accounts = methods.filter { it != AuthMethod.NONE }
        if (auth != AuthMethod.NONE && (config.auth == AuthMethod.NONE || config.secret.isEmpty())) {
            return Analysis.NeedsAuth(accounts, wrong = false)
        }
        return try {
            val source = factory.create(config.copy(url = url, auth = auth), http)
            val info = source.connect()
            if (source is IndexSource) {
                val entries = source.entries()
                return if (entries.isEmpty()) {
                    Analysis.Rejected(Rejection.UNKNOWN_JSON)
                } else {
                    Analysis.Index(factory, url, auth, entries)
                }
            }
            val capabilities = source.capabilities()
            val page = source.catalog()
            val silent = if (source is StreamingSource) audioFailure(source, page.tracks, config.allowHttp) else null
            if (silent != null) {
                Analysis.Rejected(Rejection.AUDIO_UNAVAILABLE, silent)
            } else if (factory.isDocument && page.tracks.isEmpty() && page.next == null) {
                Analysis.Rejected(Rejection.NO_AUDIO)
            } else {
                Analysis.Found(factory, url, auth, info, capabilities, page.tracks, page.next == null)
            }
        } catch (e: SourceException) {
            if (e.problem == Problem.WRONG_CREDENTIALS && accounts.isNotEmpty()) {
                Analysis.NeedsAuth(accounts, wrong = auth != AuthMethod.NONE)
            } else {
                Analysis.Rejected(Rejection.PROBLEM, e.problem)
            }
        }
    }

    /** Un catálogo solo sirve si de verdad entrega audio: se piden los primeros bytes. */
    private fun audioFailure(source: StreamingSource, tracks: List<RemoteTrack>, allowHttp: Boolean): Problem? {
        var problem: Problem? = null
        for (track in tracks.take(3)) {
            problem = try {
                val request = source.stream(TrackRef(track.id, track.locator))
                val playable = http.audio(request, allowHttp, length = 2).use { it.body.read() >= 0 }
                if (playable) return null else Problem.SERVER_ERROR
            } catch (e: SourceException) {
                e.problem
            } catch (e: java.io.IOException) {
                Problem.UNREACHABLE
            }
        }
        return problem
    }

    /** Enlace estándar de autodescubrimiento de un feed en una página web. */
    private fun alternate(probe: Probe): String? {
        if (!isHtml(probe)) return null
        for (match in Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(probe.text.take(200_000))) {
            val tag = match.value
            if (!attribute(tag, "rel").equals("alternate", ignoreCase = true)) continue
            if (attribute(tag, "type")?.lowercase() !in FEED_TYPES) continue
            val href = attribute(tag, "href")?.replace("&amp;", "&") ?: continue
            return runCatching { UrlPolicy.child(probe.url, href, false, resolve) }.getOrNull()
        }
        return null
    }

    private fun attribute(tag: String, name: String): String? =
        Regex("\\s$name\\s*=\\s*([\"'])(.*?)\\1", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(2)

    private fun classify(probe: Probe): Rejection {
        if (Documents.isBinary(probe.contentType)) return Rejection.BINARY_FILE
        if (probe.text.trimStart().startsWith("#EXTM3U") && probe.text.contains("#EXT-X-")) return Rejection.HLS_STREAM
        val json = json(probe.text)
        return when {
            json != null && listsCode(json) -> Rejection.EXTENSIONS
            json != null -> Rejection.UNKNOWN_JSON
            isHtml(probe) -> Rejection.WEB_PAGE
            else -> Rejection.UNKNOWN_FORMAT
        }
    }

    private fun isHtml(probe: Probe): Boolean {
        val start = probe.text.trimStart().take(100).lowercase()
        return probe.contentType == "text/html" || start.startsWith("<!doctype html") || start.startsWith("<html")
    }

    private fun json(text: String): Any? {
        val start = text.trimStart().firstOrNull()
        if (start != '{' && start != '[') return null
        return runCatching { JSONTokener(text).nextValue() }.getOrNull()
            ?.takeIf { it is JSONObject || it is JSONArray }
    }

    /** Repositorios de extensiones instalables: se reconocen para explicar por qué no se admiten. */
    private fun listsCode(json: Any): Boolean {
        if (json is JSONObject && listOf("extensions", "plugins", "addons").any { json.optJSONArray(it) != null }) {
            return true
        }
        val list = json as? JSONArray ?: return false
        return (0 until minOf(list.length(), 50)).any { index ->
            val entry = list.optJSONObject(index) ?: return@any false
            entry.keys().asSequence().any { key ->
                val value = entry.optString(key).substringBefore('?').lowercase()
                CODE.any(value::endsWith)
            }
        }
    }

    private fun rebase(typed: String, final: String): String? = runCatching {
        val from = URI(typed)
        val to = URI(final)
        if (UrlPolicy.sameOrigin(typed, final)) return@runCatching null
        val port = if (to.port >= 0) ":${to.port}" else ""
        "${to.scheme}://${to.host}$port${from.rawPath.orEmpty()}"
    }.getOrNull()

    private companion object {
        val FATAL = setOf(
            Problem.BAD_ADDRESS, Problem.HTTP_NOT_ALLOWED, Problem.BLOCKED_ADDRESS,
            Problem.CERTIFICATE, Problem.TOO_LARGE,
        )
        val FEED_TYPES = setOf("application/feed+json", "application/rss+xml", "application/xspf+xml")
        val CODE = listOf(".js", ".apk", ".jar", ".dex", ".cs3", ".aix", ".sflx", ".spotiflac-ext")
    }
}
