package app.sonora.repository.api

/*
 * Contrato de una fuente. Cada capacidad es una interfaz aparte: un adaptador solo implementa
 * las que su protocolo ofrece. Todas las llamadas bloquean; hay que hacerlas fuera del hilo principal.
 *
 * Una fuente puede ser solo de metadatos: si no implementa [StreamingSource], la app no ofrece reproducirla.
 */

interface MusicSource {
    /** Comprueba el acceso y devuelve la identidad que declara la fuente. */
    fun connect(): SourceInfo

    /** Capacidades efectivas, ya descontados los permisos de este usuario. Llamar tras [connect]. */
    fun capabilities(): Set<Capability>
}

interface CatalogSource : MusicSource {
    /** [page] es null para la primera página y después el valor de [TrackPage.next]. */
    fun catalog(page: String? = null): TrackPage
}

interface SearchableSource : CatalogSource {
    fun search(query: String, limit: Int = 50): List<RemoteTrack>
}

interface ArtworkSource : MusicSource {
    fun artwork(ref: String): ByteArray
}

interface StreamingSource : MusicSource {
    fun stream(track: TrackRef): MediaRequest
}

interface DownloadSource : MusicSource {
    fun download(track: TrackRef): MediaRequest
}

interface ChangeAwareSource : MusicSource {
    /** Cambia cuando cambia el catálogo. Null si el servidor no lo informa. */
    fun revision(): String?
}

/** Capacidades que se deducen de las interfaces implementadas. */
fun MusicSource.implemented(): Set<Capability> = buildSet {
    if (this@implemented is CatalogSource) {
        add(Capability.CATALOG)
        add(Capability.QUALITY)
    }
    if (this@implemented is SearchableSource) add(Capability.SEARCH)
    if (this@implemented is ArtworkSource) add(Capability.ARTWORK)
    if (this@implemented is StreamingSource) add(Capability.STREAM)
    if (this@implemented is DownloadSource) add(Capability.DOWNLOAD)
    if (this@implemented is ChangeAwareSource) add(Capability.CHANGES)
}

/**
 * Tipo de fuente. Se descubre con `java.util.ServiceLoader`: un tipo nuevo es un módulo con un archivo
 * `META-INF/services/app.sonora.repository.api.ProviderFactory`, incluido al compilar la app.
 * No se carga código descargado.
 */
interface ProviderFactory {
    val type: String
    val label: String
    val authMethods: List<AuthMethod>

    /** Orden de la detección automática: menor primero. */
    val detectionOrder: Int

    /** Valida y normaliza la dirección escrita por el usuario. */
    fun normalize(address: String, allowHttp: Boolean): String

    /** True si en la dirección responde este protocolo. No envía credenciales. */
    fun detect(url: String, http: HttpClient): Boolean

    fun create(config: SourceConfig, http: HttpClient): CatalogSource
}

class ProviderRegistry(factories: Iterable<ProviderFactory>) {
    val factories: List<ProviderFactory> = factories.sortedBy { it.detectionOrder }

    init {
        require(this.factories.map { it.type }.toSet().size == this.factories.size) { "Tipos repetidos" }
    }

    fun factory(type: String): ProviderFactory? = factories.firstOrNull { it.type == type }

    /** Busca qué tipo responde. Lanza [SourceException] si la dirección no es válida o nada responde. */
    fun detect(address: String, allowHttp: Boolean, http: HttpClient): ProviderFactory {
        UrlPolicy.document(address, allowHttp)
        var failure: Problem? = null
        for (factory in factories) {
            try {
                if (factory.detect(factory.normalize(address, allowHttp), http)) return factory
            } catch (e: SourceException) {
                if (e.problem == Problem.UNREACHABLE || e.problem == Problem.CERTIFICATE) failure = e.problem
            }
        }
        throw SourceException(failure ?: Problem.NOT_RECOGNIZED)
    }

    companion object {
        fun installed(): ProviderRegistry = ProviderRegistry(
            java.util.ServiceLoader.load(ProviderFactory::class.java, ProviderFactory::class.java.classLoader),
        )
    }
}
