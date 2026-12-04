package app.sonora.repository.api

import java.net.URI

/**
 * Dominios de servicios comerciales: solo se usan mediante un proveedor nativo oficial, nunca desde una
 * extensión ni desde una fuente deducida automáticamente. No puede cubrir intermediarios desconocidos.
 */
object CommercialServices {
    private val DOMAINS = listOf(
        "spotify.com", "scdn.co", "spotifycdn.com", "tidal.com", "qobuz.com", "deezer.com", "dzcdn.net",
        "music.apple.com", "itunes.apple.com", "youtube.com", "youtu.be", "googlevideo.com",
        "soundcloud.com", "sndcdn.com", "bandcamp.com", "bcbits.com", "bugs.co.kr", "melon.com",
        "genie.co.kr", "jiosaavn.com", "saavncdn.com", "beatport.com",
    )

    fun matches(url: String): Boolean {
        val host = runCatching { URI(url).host }.getOrNull()?.lowercase()?.trimEnd('.') ?: return false
        // Amazon Music tiene un dominio por país: music.amazon.com, music.amazon.com.mx...
        if (host.startsWith("music.amazon.") || ".music.amazon." in host) return true
        return DOMAINS.any { host == it || host.endsWith(".$it") }
    }
}
