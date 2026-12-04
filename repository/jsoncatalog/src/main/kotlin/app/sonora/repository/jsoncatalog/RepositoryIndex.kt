package app.sonora.repository.jsoncatalog

import app.sonora.repository.api.AuthMethod
import app.sonora.repository.api.Capability
import app.sonora.repository.api.CatalogSource
import app.sonora.repository.api.ConfigImport
import app.sonora.repository.api.DocumentContext
import app.sonora.repository.api.HttpClient
import app.sonora.repository.api.ImportedRepository
import app.sonora.repository.api.IndexSource
import app.sonora.repository.api.Probe
import app.sonora.repository.api.ProviderFactory
import app.sonora.repository.api.SourceConfig
import app.sonora.repository.api.SourceInfo
import app.sonora.repository.api.TrackPage
import app.sonora.repository.api.UrlPolicy
import app.sonora.repository.api.parseObject

/** Índice `{"sonora_repositories":1,...}`, público o protegido con cuenta o clave. */
class RepositoryIndexProvider : ProviderFactory {
    override val type = "index"
    override val label = "Índice de repositorios"
    override val authMethods = listOf(AuthMethod.NONE, AuthMethod.PASSWORD, AuthMethod.API_KEY)
    override val detectionOrder = 0
    override val isDocument = true

    override fun recognizes(document: Probe): Boolean = parseObject(document.text).has("sonora_repositories")

    override fun normalize(address: String, allowHttp: Boolean): String = UrlPolicy.document(address, allowHttp)

    override fun create(config: SourceConfig, http: HttpClient): CatalogSource =
        RepositoryIndexSource(config.copy(url = normalize(config.url, config.allowHttp)), http)
}

class RepositoryIndexSource(config: SourceConfig, http: HttpClient) : DocumentContext(config, http), IndexSource {
    private var cached: List<ImportedRepository>? = null

    private fun read(): List<ImportedRepository> {
        val probe = document(config.url)
        return ConfigImport.remote(probe.text, probe.url, config.allowHttp, http.resolve)
    }

    override fun connect(): SourceInfo {
        cached = read()
        return SourceInfo()
    }

    override fun capabilities(): Set<Capability> = setOf(Capability.INDEX)

    override fun catalog(page: String?) = TrackPage(emptyList())

    override fun entries(): List<ImportedRepository> = cached ?: read().also { cached = it }
}
