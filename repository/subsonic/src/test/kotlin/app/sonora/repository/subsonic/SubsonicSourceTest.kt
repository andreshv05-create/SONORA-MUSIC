package app.sonora.repository.subsonic

import app.sonora.repository.api.AuthMethod
import app.sonora.repository.api.HttpClient
import app.sonora.repository.api.Problem
import app.sonora.repository.api.SourceConfig
import app.sonora.repository.api.SourceException
import app.sonora.repository.api.TrackRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubsonicSourceTest {
    private fun source(auth: AuthMethod) =
        SubsonicSource(SourceConfig("https://a.com", "ana", "sesame", auth), HttpClient())

    @Test
    fun tokenMatchesDocumentedExample() {
        assertEquals("26719a1196d2a940705a59634eb18eab", SubsonicSource.token("sesame", "c19b2d"))
    }

    @Test
    fun passwordNeverTravelsAndApiKeyOmitsUser() {
        val password = source(AuthMethod.PASSWORD).stream(TrackRef("1")).url
        assertFalse(password.contains("sesame"))
        assertTrue(password.contains("&format=raw"))
        val key = source(AuthMethod.API_KEY).stream(TrackRef("1")).url
        assertTrue(key.contains("apiKey=sesame"))
        assertFalse(key.contains("&u="))
    }

    @Test
    fun errorsAreClassified() {
        fun problem(text: String) = try {
            SubsonicSource.parseResponse(text)
            null
        } catch (e: SourceException) {
            e.problem
        }
        assertEquals(Problem.WRONG_CREDENTIALS, problem("""{"subsonic-response":{"status":"failed","error":{"code":40}}}"""))
        assertEquals(Problem.NOT_RECOGNIZED, problem("<html>"))
    }
}
