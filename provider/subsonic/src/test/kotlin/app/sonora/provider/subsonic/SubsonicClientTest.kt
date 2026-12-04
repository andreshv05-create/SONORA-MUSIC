package app.sonora.provider.subsonic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubsonicClientTest {
    private fun problem(block: () -> Unit): Problem? = try {
        block()
        null
    } catch (e: SubsonicException) {
        e.problem
    }

    @Test
    fun addressIsNormalized() {
        assertEquals("https://music.example.com", SubsonicClient.normalizeAddress("music.example.com/", false))
        assertEquals("https://a.com:4533/nav", SubsonicClient.normalizeAddress("https://a.com:4533/nav/rest/", false))
        assertEquals(Problem.HTTP_NOT_ALLOWED, problem { SubsonicClient.normalizeAddress("http://a.com", false) })
        assertEquals(Problem.BAD_ADDRESS, problem { SubsonicClient.normalizeAddress("https://u:p@a.com", true) })
        assertEquals(Problem.BAD_ADDRESS, problem { SubsonicClient.normalizeAddress("ftp://a.com", true) })
    }

    @Test
    fun tokenMatchesDocumentedExample() {
        assertEquals("26719a1196d2a940705a59634eb18eab", SubsonicClient.token("sesame", "c19b2d"))
    }

    @Test
    fun passwordNeverTravelsAndApiKeyOmitsUser() {
        val password = SubsonicClient("a.com", "ana", "sesame", AuthType.PASSWORD, false).streamUrl("1")
        assertFalse(password.contains("sesame"))
        assertTrue(password.contains("&format=raw"))
        val key = SubsonicClient("a.com", "ana", "k1", AuthType.API_KEY, false).streamUrl("1")
        assertTrue(key.contains("apiKey=k1"))
        assertFalse(key.contains("&u="))
    }

    @Test
    fun errorsAreClassified() {
        val failed = """{"subsonic-response":{"status":"failed","error":{"code":40}}}"""
        assertEquals(Problem.WRONG_CREDENTIALS, problem { SubsonicClient.parseResponse(failed) })
        assertEquals(Problem.NOT_SUBSONIC, problem { SubsonicClient.parseResponse("<html>") })
    }

    @Test
    fun inviteRoundTripCarriesNoCredentials() {
        val invite = Invite("https://a.com/music", "Casa de Ana & Co", "Ana")
        assertEquals(invite, Invite.parse("Únete:\n" + invite.toLink() + "\n"))
        assertNull(Invite.parse("sonora://invite?url=https%3A%2F%2Fu%3Ap%40a.com&name=x"))
        assertNull(Invite.parse("sonora://invite?url=file%3A%2F%2F%2Fx"))
    }
}
