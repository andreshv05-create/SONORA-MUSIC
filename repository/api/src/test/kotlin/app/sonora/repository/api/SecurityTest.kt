package app.sonora.repository.api

import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SecurityTest {
    private fun problem(block: () -> Unit): Problem? = try {
        block()
        null
    } catch (e: SourceException) {
        e.problem
    }

    private fun address(text: String): (String) -> List<InetAddress> = { listOf(InetAddress.getByName(text)) }

    @Test
    fun onlyHttpSchemesWithoutCredentials() {
        assertEquals("https://music.example.com", UrlPolicy.server("music.example.com/", false))
        assertEquals("https://a.com:4533/nav", UrlPolicy.server("https://a.com:4533/nav/", false))
        assertEquals("https://a.com/f.json?x=1", UrlPolicy.document("a.com/f.json?x=1", false))
        for (bad in listOf("file:///etc/passwd", "javascript:alert(1)", "content://x", "https://u:p@a.com", "")) {
            assertEquals(bad, Problem.BAD_ADDRESS, problem { UrlPolicy.server(bad, true) })
        }
        assertEquals(Problem.HTTP_NOT_ALLOWED, problem { UrlPolicy.server("http://a.com", false) })
    }

    @Test
    fun contentCannotPointInsideTheNetwork() {
        val feed = "https://catalog.example/feed.json"
        for (internal in listOf("127.0.0.1", "10.0.0.5", "192.168.1.1", "169.254.169.254", "100.64.0.1", "::1", "fd00::1")) {
            assertEquals(
                internal,
                Problem.BLOCKED_ADDRESS,
                problem { UrlPolicy.child(feed, "https://evil.example/a.mp3", false, address(internal)) },
            )
        }
        assertEquals("https://cdn.example/a.mp3", UrlPolicy.child(feed, "https://cdn.example/a.mp3", false, address("93.184.216.34")))
        assertEquals("https://catalog.example/a.mp3", UrlPolicy.child(feed, "a.mp3", false, address("127.0.0.1")))
        assertEquals(Problem.HTTP_NOT_ALLOWED, problem { UrlPolicy.child(feed, "http://cdn.example/a.mp3", true) })
    }

    @Test
    fun responsesAreLimitedAndRedirectsNeedPermission() {
        val big = HttpClient { HttpResponse(200, emptyMap(), ByteArray(2_000).inputStream()) }
        assertEquals(Problem.TOO_LARGE, problem { big.bytes(HttpRequest("https://a.com"), limit = 1_000) })
        val moved = HttpClient { HttpResponse(302, mapOf("location" to "https://b.com"), ByteArray(0).inputStream()) }
        assertEquals(Problem.REDIRECT, problem { moved.text(HttpRequest("https://a.com")) })
        // Un bucle se corta.
        assertEquals(Problem.REDIRECT, problem { moved.text(HttpRequest("https://a.com")) { _, to -> to } })
    }

    @Test
    fun invitesAndImportsCarryNoCredentials() {
        val invite = Invite("https://a.com/music", "Casa de Ana & Co", "Ana", "jellyfin")
        assertEquals(invite, Invite.parse("Únete:\n" + invite.toLink() + "\n"))
        assertNull(Invite.parse("sonora://invite?url=https%3A%2F%2Fu%3Ap%40a.com&name=x"))
        assertNull(Invite.parse("sonora://invite?url=file%3A%2F%2F%2Fx"))
        val imported = ConfigImport.parse(
            """{"sonora_repositories":1,"repositories":[
               {"url":"a.com","type":"subsonic","password":"x","allowHttp":true,"priority":99},
               {"url":"file:///x"}]}""",
        )
        assertEquals(listOf(ImportedRepository("https://a.com", "subsonic", "https://a.com", "", "", 9)), imported)
        assertEquals(Problem.NOT_RECOGNIZED, problem { ConfigImport.parse("[]") })
    }
}
