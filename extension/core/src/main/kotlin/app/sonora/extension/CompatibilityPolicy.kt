package app.sonora.extension

import app.sonora.repository.api.CommercialServices
import app.sonora.repository.api.Resolver
import app.sonora.repository.api.SourceException
import app.sonora.repository.api.UrlPolicy
import app.sonora.repository.api.systemResolver
import java.net.URI
import java.security.MessageDigest
import org.json.JSONException
import org.json.JSONObject

/**
 * Motor de reglas. [evaluate] decide antes de descargar; [verify] comprueba lo descargado.
 * No guarda estado ni descarga nada; resuelve nombres para bloquear direcciones de la red interna,
 * así que no se llama desde el hilo principal.
 */
class CompatibilityPolicy(
    private val appVersion: String,
    /** Tipos de `ProviderRegistry` incluidos en este APK. */
    private val nativeProviders: Set<String>,
    private val resolve: Resolver = systemResolver,
) {
    init {
        require(Versions.valid(appVersion))
    }

    /** [registryUrl] es la dirección final del registro; [allowHttp], el permiso que el usuario le dio. */
    fun evaluate(
        entry: ExtensionEntry,
        format: RegistryFormat,
        registryUrl: String,
        allowHttp: Boolean = false,
    ): Evaluation {
        if (format == RegistryFormat.FOREIGN) return Evaluation(setOf(Reason.FOREIGN_REGISTRY, Reason.CODE))
        val reasons = LinkedHashSet<Reason>()
        var url: String? = null
        var domain: String? = null

        if (!Versions.valid(entry.version)) reasons += Reason.BAD_VERSION
        entry.minAppVersion?.let { required ->
            val difference = Versions.compare(required, appVersion)
            if (difference == null) reasons += Reason.BAD_VERSION else if (difference > 0) reasons += Reason.NEWER_APP
        }

        when (entry.kind) {
            ExtensionKind.CODE -> reasons += Reason.CODE
            ExtensionKind.UNKNOWN -> reasons += Reason.UNKNOWN_KIND
            ExtensionKind.MANIFEST -> {
                if (entry.url == null) reasons += Reason.MISSING_URL
                if (entry.sha256 == null) reasons += Reason.MISSING_HASH
            }
            ExtensionKind.SOURCE -> if (entry.url == null) reasons += Reason.MISSING_URL
            ExtensionKind.NATIVE -> if (entry.provider !in nativeProviders) {
                // Puede venir en una versión posterior si la entrada la pide.
                if (Reason.NEWER_APP !in reasons) reasons += Reason.UNKNOWN_PROVIDER
            }
        }
        if (entry.sha256 != null && !HASH.matches(entry.sha256)) reasons += Reason.BAD_HASH

        entry.url?.let { address ->
            // Se mira antes de resolver: no se consulta nada de un servicio comercial.
            val absolute = runCatching { UrlPolicy.absolute(registryUrl, address).toString() }.getOrNull()
            if (absolute != null && CommercialServices.matches(absolute)) {
                reasons += Reason.COMMERCIAL_SERVICE
            } else if (absolute != null && isCode(absolute)) {
                reasons += Reason.CODE
            } else {
                try {
                    url = UrlPolicy.child(registryUrl, address, allowHttp, resolve)
                    domain = URI(url!!).host
                } catch (e: SourceException) {
                    reasons += Reason.ADDRESS_NOT_ALLOWED
                }
            }
        }

        return Evaluation(
            reasons = reasons,
            url = url.takeIf { reasons.isEmpty() },
            domain = domain,
            mayDownload = reasons.isEmpty() && !entry.license.isNullOrBlank(),
        )
    }

    /**
     * Comprueba el archivo descargado de una entrada ya aceptada. El esquema completo de un manifiesto lo
     * valida su adaptador al instalarlo.
     */
    fun verify(entry: ExtensionEntry, content: ByteArray): Set<Reason> {
        val reasons = LinkedHashSet<Reason>()
        val expected = entry.sha256
        if (expected != null && !expected.equals(sha256(content), ignoreCase = true)) reasons += Reason.HASH_MISMATCH
        if (entry.kind == ExtensionKind.MANIFEST) {
            if (expected == null) reasons += Reason.MISSING_HASH
            val manifest = try {
                JSONObject(content.decodeToString().removePrefix("﻿"))
            } catch (e: JSONException) {
                null
            }
            if (manifest?.optInt("sonora_manifest") != 1) reasons += Reason.BAD_CONTENT
        }
        return reasons
    }

    private fun isCode(url: String): Boolean {
        val path = runCatching { URI(url).path }.getOrNull().orEmpty().lowercase()
        return CODE_FILES.any(path::endsWith)
    }

    companion object {
        private val HASH = Regex("[0-9a-fA-F]{64}")
        private val CODE_FILES = listOf(
            ".js", ".mjs", ".py", ".apk", ".aab", ".dex", ".jar", ".so", ".class", ".zip", ".sflx",
            ".spotiflac-ext", ".cs3", ".aix", ".sh", ".exe",
        )

        fun sha256(content: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }
    }
}
