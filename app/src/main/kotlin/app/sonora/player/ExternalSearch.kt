package app.sonora.player

import java.net.URLEncoder

/**
 * Abre la búsqueda en la web o app oficial de cada servicio. No usa sus APIs,
 * no lee resultados y no necesita credenciales.
 */
enum class ExternalSearch(val label: String, private val prefix: String) {
    SPOTIFY("Spotify", "https://open.spotify.com/search/"),
    YOUTUBE_MUSIC("YouTube Music", "https://music.youtube.com/search?q="),
    TIDAL("TIDAL", "https://tidal.com/search?q="),
    QOBUZ("Qobuz", "https://www.qobuz.com/us-en/search?q="),
    APPLE_MUSIC("Apple Music", "https://music.apple.com/search?term="),
    DEEZER("Deezer", "https://www.deezer.com/search/"),
    SOUNDCLOUD("SoundCloud", "https://soundcloud.com/search?q="),
    AMAZON_MUSIC("Amazon Music", "https://music.amazon.com/search/"),
    BANDCAMP("Bandcamp", "https://bandcamp.com/search?q="),
    ;

    fun url(query: String): String =
        prefix + URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20")
}
