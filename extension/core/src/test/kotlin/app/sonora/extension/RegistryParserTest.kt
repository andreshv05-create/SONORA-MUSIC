package app.sonora.extension

import app.sonora.repository.api.Problem
import app.sonora.repository.api.SourceException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RegistryParserTest {
    private fun problem(text: String): Problem =
        (runCatching { RegistryParser.parse(text) }.exceptionOrNull() as SourceException).problem

    private fun own(vararg entries: String) =
        RegistryParser.parse("""{"sonora_registry":1,"name":"R","extensions":[${entries.joinToString()}]}""")

    @Test
    fun readsEveryFieldOfEachKind() {
        val registry = own(
            """{"id":"a","name":"x","display_name":"Mi API","version":"1.2","kind":"manifest","url":"m.json",
                "sha256":"ab","license":"CC0-1.0","description":"d","category":"musica","tags":["uno",2,"dos"],
                "icon":"i.png","min_app_version":"0.9.0","updated_at":"2026-12-01"}""",
            """{"id":"b","version":"1","kind":"Source","url":"https://m.test/feed"}""",
            """{"id":"c","version":"1","kind":"native","provider":"jellyfin"}""",
        )
        assertEquals("R" to RegistryFormat.SONORA, registry.name to registry.format)
        assertEquals(
            ExtensionEntry(
                id = "a", name = "Mi API", version = "1.2", kind = ExtensionKind.MANIFEST, url = "m.json",
                sha256 = "ab", license = "CC0-1.0", description = "d", category = "musica",
                tags = listOf("uno", "dos"), iconUrl = "i.png", minAppVersion = "0.9.0", updatedAt = "2026-12-01",
            ),
            registry.entries[0],
        )
        assertEquals(listOf(ExtensionKind.SOURCE, ExtensionKind.NATIVE), registry.entries.drop(1).map { it.kind })
        assertEquals("jellyfin", registry.entries[2].provider)
    }

    @Test
    fun codeAndUnknownKindsAreRecognised() {
        val registry = own(
            """{"id":"a","version":"1","kind":"javascript"}""",
            """{"id":"b","version":"1","kind":"manifest","runtime":"python"}""",
            """{"id":"c","version":"1","kind":"otra"}""",
            """{"id":"d","version":"1"}""",
        )
        assertEquals(
            listOf(ExtensionKind.CODE, ExtensionKind.CODE, ExtensionKind.UNKNOWN, ExtensionKind.UNKNOWN),
            registry.entries.map { it.kind },
        )
    }

    @Test
    fun foreignRegistriesCanBeBrowsedButTheirPackagesAreNotRead() {
        val text = """{"extensions":[{"id":"x","display_name":"Equis","version":"2.0","category":"metadata",
            "download_url":"https://a.test/x.sflx","sha256":"ab","icon_url":"https://a.test/i.png"}]}"""
        val registry = RegistryParser.parse(text)
        val entry = registry.entries.single()
        assertEquals(RegistryFormat.FOREIGN, registry.format)
        assertEquals(listOf("Equis", "2.0", "metadata"), listOf(entry.name, entry.version, entry.category))
        assertEquals(ExtensionKind.CODE, entry.kind)
        assertNull(entry.url)
        assertNull(entry.sha256)
        assertEquals(RegistryFormat.FOREIGN, RegistryParser.parse("""[{"id":"x","version":"1"}]""").format)
    }

    @Test
    fun invalidAndRepeatedIdentifiersAreDiscarded() {
        val registry = own(
            """{"id":"ok","version":"1"}""", """{"id":"ok","version":"2"}""",
            """{"id":"../fuera","version":"1"}""", """{"version":"1"}""", "3",
        )
        assertEquals(listOf("ok" to "1"), registry.entries.map { it.id to it.version })
        assertEquals(4, registry.discarded)
    }

    @Test
    fun otherContentIsRejected() {
        assertEquals(Problem.NOT_RECOGNIZED, problem("<html>"))
        assertEquals(Problem.NOT_RECOGNIZED, problem("""{"items":[]}"""))
        assertEquals(Problem.NOT_RECOGNIZED, problem("""[{"id":"a"}]"""))
        assertEquals(Problem.NOT_RECOGNIZED, problem("""{"sonora_registry":2,"extensions":[]}"""))
    }

    @Test
    fun sizeAndEntryLimits() {
        assertEquals(Problem.TOO_LARGE, problem(" ".repeat(RegistryParser.MAX_CHARS + 1)))
        val many = (0..RegistryParser.MAX_ENTRIES).joinToString { """{"id":"e$it","version":"1"}""" }
        assertEquals(Problem.TOO_LARGE, problem("""{"sonora_registry":1,"extensions":[$many]}"""))
    }
}
