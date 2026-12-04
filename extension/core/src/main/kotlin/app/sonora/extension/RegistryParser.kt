package app.sonora.extension

import app.sonora.repository.api.Problem
import app.sonora.repository.api.SourceException
import app.sonora.repository.api.text
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/** Lee un `registry.json`. No descarga nada ni decide si algo se puede instalar. */
object RegistryParser {
    const val MAX_CHARS = 1024 * 1024
    const val MAX_ENTRIES = 500
    private val ID = Regex("[A-Za-z0-9._-]{1,100}")

    fun parse(text: String): ExtensionRegistry {
        if (text.length > MAX_CHARS) throw SourceException(Problem.TOO_LARGE)
        val root = try {
            JSONTokener(text.removePrefix("﻿")).nextValue()
        } catch (e: JSONException) {
            throw SourceException(Problem.NOT_RECOGNIZED)
        }
        val own = root is JSONObject && root.has("sonora_registry")
        val list: JSONArray = when {
            own -> {
                if ((root as JSONObject).optInt("sonora_registry") != 1) throw SourceException(Problem.NOT_RECOGNIZED)
                root.optJSONArray("extensions")
            }
            root is JSONObject -> root.optJSONArray("extensions") ?: root.optJSONArray("plugins")
            else -> root as? JSONArray
        } ?: throw SourceException(Problem.NOT_RECOGNIZED)
        if (list.length() > MAX_ENTRIES) throw SourceException(Problem.TOO_LARGE)

        val entries = LinkedHashMap<String, ExtensionEntry>()
        var discarded = 0
        for (index in 0 until list.length()) {
            val item = list.optJSONObject(index)
            val entry = item?.let { if (own) own(it) else foreign(it) }
            if (entry == null || entry.id in entries) discarded++ else entries[entry.id] = entry
        }
        // Una lista cualquiera de objetos no es un registro de extensiones.
        if (!own && entries.values.none { it.version.isNotEmpty() }) throw SourceException(Problem.NOT_RECOGNIZED)
        return ExtensionRegistry(
            name = (root as? JSONObject)?.text("name", 80).orEmpty(),
            format = if (own) RegistryFormat.SONORA else RegistryFormat.FOREIGN,
            entries = entries.values.toList(),
            discarded = discarded,
        )
    }

    private fun own(item: JSONObject): ExtensionEntry? = common(item)?.copy(
        kind = kind(item),
        url = item.text("url", 2000),
        sha256 = item.text("sha256", 100),
        provider = item.text("provider", 40),
        license = item.text("license", 100),
        minAppVersion = item.text("min_app_version", 40),
    )

    /** Solo lo que sirve para mostrarla. A propósito no se lee la dirección de su paquete. */
    private fun foreign(item: JSONObject): ExtensionEntry? = common(item)

    private fun common(item: JSONObject): ExtensionEntry? {
        val id = item.text("id", 101) ?: item.text("name", 101) ?: return null
        if (!ID.matches(id)) return null
        val tags = item.optJSONArray("tags")
        return ExtensionEntry(
            id = id,
            name = item.text("display_name", 80) ?: item.text("name", 80) ?: id,
            version = item.text("version", 40).orEmpty(),
            // En un registro ajeno todo lo que se ofrece es un paquete de código.
            kind = ExtensionKind.CODE,
            description = item.text("description", 300).orEmpty(),
            category = item.text("category", 40).orEmpty(),
            tags = (0 until minOf(tags?.length() ?: 0, 20))
                .mapNotNull { (tags!!.opt(it) as? String)?.trim()?.take(30)?.takeIf(String::isNotEmpty) },
            iconUrl = item.text("icon", 2000) ?: item.text("icon_url", 2000),
            updatedAt = item.text("updated_at", 40),
        )
    }

    private fun kind(item: JSONObject): ExtensionKind {
        // Declarar un entorno de ejecución es declarar código, diga lo que diga `kind`.
        if (item.text("runtime", 40) != null) return ExtensionKind.CODE
        return when (item.text("kind", 20)?.lowercase()) {
            "manifest" -> ExtensionKind.MANIFEST
            "source" -> ExtensionKind.SOURCE
            "native" -> ExtensionKind.NATIVE
            "code", "javascript", "js", "python", "apk", "dex", "jar", "sflx" -> ExtensionKind.CODE
            else -> ExtensionKind.UNKNOWN
        }
    }
}
