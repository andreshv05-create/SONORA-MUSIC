package app.sonora.repository.openformats

import app.sonora.repository.api.Problem
import app.sonora.repository.api.SourceException
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/** XML ajeno: se rechaza cualquier DTD o entidad propia antes de interpretarlo. */
internal fun parseXml(text: String): Element {
    if (text.contains("<!DOCTYPE", ignoreCase = true) || text.contains("<!ENTITY", ignoreCase = true)) {
        throw SourceException(Problem.NOT_RECOGNIZED)
    }
    return try {
        val factory = DocumentBuilderFactory.newInstance()
        // El texto ya está decodificado; se vuelve a codificar en UTF-8 sin la declaración original.
        val body = text.trimStart().replaceFirst(Regex("^<\\?xml[^>]*\\?>"), "")
        factory.newDocumentBuilder().parse(body.byteInputStream()).documentElement
    } catch (e: Exception) {
        throw SourceException(Problem.NOT_RECOGNIZED)
    }
}

internal fun Element.children(name: String): List<Element> {
    val nodes = childNodes
    return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }.filter { it.tagName == name }
}

internal fun Element.value(name: String, max: Int = 500): String? =
    children(name).firstOrNull()?.textContent?.trim()?.take(max)?.takeIf { it.isNotEmpty() }
