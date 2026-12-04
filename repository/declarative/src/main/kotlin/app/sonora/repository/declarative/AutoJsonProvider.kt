package app.sonora.repository.declarative

import app.sonora.repository.api.AuthMethod
import app.sonora.repository.api.Capability
import app.sonora.repository.api.Licenses
import app.sonora.repository.api.implemented
import app.sonora.repository.api.CatalogSource
import app.sonora.repository.api.CommercialServices
import app.sonora.repository.api.Documents
import app.sonora.repository.api.HttpClient
import app.sonora.repository.api.Probe
import app.sonora.repository.api.Problem
import app.sonora.repository.api.ProviderFactory
import app.sonora.repository.api.SourceConfig
import app.sonora.repository.api.SourceException
import app.sonora.repository.api.SourceInfo
import app.sonora.repository.api.UrlPolicy
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/**
 * JSON sin formato conocido: busca una lista de objetos con enlaces a archivos de audio y deduce sus campos.
 * Solo permite descargar lo que lleve una licencia Creative Commons o de dominio público. No prueba direcciones que no estén en el documento.
 */
class AutoJsonProvider : ProviderFactory {
    override val type = "autojson"
    override val label = "JSON detectado automáticamente"
    override val authMethods = listOf(AuthMethod.NONE, AuthMethod.PASSWORD, AuthMethod.API_KEY)
    override val detectionOrder = 8
    override val isDocument = true
    override val isGuess = true

    override fun recognizes(document: Probe): Boolean = infer(document.text) != null

    override fun normalize(address: String, allowHttp: Boolean): String = UrlPolicy.document(address, allowHttp)

    override fun create(config: SourceConfig, http: HttpClient): CatalogSource =
        AutoJsonSource(config.copy(url = normalize(config.url, config.allowHttp)), http)
}

class AutoJsonSource(private val settings: SourceConfig, http: HttpClient) : ManifestSource(settings, http) {
    internal override fun mayDownload(declared: Any?, license: String?): Boolean = Licenses.allowsCopy(license)

    override fun capabilities(): Set<Capability> =
        if (catalog(null).tracks.any { it.downloadable }) implemented() else implemented() - Capability.DOWNLOAD

    internal override fun read(): Manifest {
        val probe = document(settings.url)
        val found = infer(probe.text) ?: throw SourceException(Problem.NOT_RECOGNIZED)
        if (CommercialServices.matches(probe.url)) throw SourceException(Problem.FORBIDDEN)
        val root = JSONTokener(probe.text).nextValue() as? JSONObject
        return Manifest(
            base = probe.url,
            info = SourceInfo(
                name = (root?.opt("title") ?: root?.opt("name")).let { it as? String }?.trim()?.take(80),
                description = (root?.opt("description") as? String)?.trim()?.take(300),
            ),
            auth = "",
            catalog = probe.url,
            items = found.items,
            next = found.next,
            fields = found.fields,
        )
    }
}

internal class Inferred(val items: String, val next: String?, val fields: Map<String, String>)

/** Nombres habituales de cada dato, por orden de preferencia. */
private val NAMES = mapOf(
    "title" to listOf("title", "name", "track_title", "tracktitle", "trackname", "track_name", "song"),
    "artist" to listOf("artist", "artist_name", "artistname", "artist.name", "author", "creator", "performer"),
    "album" to listOf("album", "album_name", "albumname", "album.title", "album.name", "collectionname"),
    "cover" to listOf("cover", "cover_url", "image", "artwork", "artwork_url", "thumbnail", "picture", "album.cover"),
    "id" to listOf("id", "uuid", "guid", "track_id", "trackid"),
    "duration_seconds" to listOf("duration_seconds"),
    "track" to listOf("track_number", "tracknumber", "track"),
    "year" to listOf("year"),
    "genre" to listOf("genre"),
    "license" to listOf("license", "licence"),
    "sample_rate" to listOf("sample_rate", "samplerate"),
    "bit_depth" to listOf("bit_depth", "bitdepth"),
    "bitrate_kbps" to listOf("bitrate_kbps"),
    "size_bytes" to listOf("size_bytes"),
)

internal fun infer(text: String): Inferred? {
    val start = text.trimStart().firstOrNull()
    if (start != '{' && start != '[') return null
    val root = try {
        JSONTokener(text).nextValue()
    } catch (e: JSONException) {
        return null
    }
    // La lista con más elementos que enlazan audio, hasta cuatro niveles.
    var best: Triple<String, JSONArray, String>? = null
    fun visit(value: Any?, path: List<String>) {
        if (value is JSONArray) {
            val sample = (0 until minOf(value.length(), 20)).mapNotNull { value.optJSONObject(it) }
            val links = sample.mapNotNull(::audioPath)
            val link = links.groupingBy { it }.eachCount().maxByOrNull { it.value }
            if (link != null && link.value * 2 >= sample.size && value.length() > (best?.second?.length() ?: 0)) {
                best = Triple(path.joinToString("."), value, link.key)
            }
        } else if (value is JSONObject && path.size < 4) {
            value.keys().forEach { key -> if ('.' !in key) visit(value.opt(key), path + key) }
        }
    }
    visit(root, emptyList())
    val (items, list, link) = best ?: return null
    val item = (0 until list.length()).mapNotNull { list.optJSONObject(it) }.first { audioPath(it) == link }
    val paths = paths(item).associateBy { it.first.lowercase() }
    val fields = LinkedHashMap<String, String>()
    NAMES.forEach { (field, names) ->
        names.firstNotNullOfOrNull { paths[it]?.first }?.let { fields[field] = it }
    }
    fields["url"] = link
    fields.putIfAbsent("id", link)
    fields.putIfAbsent("title", link)
    val next = (root as? JSONObject)?.let { top -> listOf("next", "next_url").firstOrNull { top.opt(it) is String } }
    return Inferred(items, next, fields)
}

/** Textos y números del objeto, incluidos los de un nivel anidado (`album.title`). */
private fun paths(item: JSONObject): List<Pair<String, Any>> = item.keys().asSequence().filter { '.' !in it }
    .flatMap { key ->
        when (val value = item.opt(key)) {
            is String, is Number -> sequenceOf(key to value)
            is JSONObject -> value.keys().asSequence().filter { '.' !in it }.mapNotNull { child ->
                val inner = value.opt(child)
                if (inner is String || inner is Number) "$key.$child" to inner else null
            }
            else -> emptySequence()
        }
    }.toList()

private fun audioPath(item: JSONObject): String? = paths(item).firstOrNull { (_, value) ->
    val path = (value as? String)?.substringBefore('?')?.substringBefore('#') ?: return@firstOrNull false
    path.substringAfterLast('/').substringAfterLast('.', "").lowercase() in Documents.AUDIO
}?.first
