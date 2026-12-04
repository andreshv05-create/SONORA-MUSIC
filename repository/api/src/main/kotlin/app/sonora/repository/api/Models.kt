package app.sonora.repository.api

import java.io.IOException

/** Lo que una fuente sabe hacer de verdad. Se muestra al usuario y limita lo que la app intenta. */
enum class Capability { CATALOG, SEARCH, ARTWORK, QUALITY, STREAM, DOWNLOAD, CHANGES, INDEX }

enum class AuthMethod { NONE, PASSWORD, API_KEY }

enum class Problem {
    BAD_ADDRESS, HTTP_NOT_ALLOWED, BLOCKED_ADDRESS, UNREACHABLE, CERTIFICATE, REDIRECT, NOT_RECOGNIZED,
    WRONG_CREDENTIALS, AUTH_NOT_SUPPORTED, FORBIDDEN, TOO_LARGE, SERVER_ERROR, SECRET_MISSING,
}

class SourceException(val problem: Problem) : IOException(problem.name)

data class SourceConfig(
    val url: String,
    val username: String = "",
    val secret: String = "",
    val auth: AuthMethod = AuthMethod.NONE,
    val allowHttp: Boolean = false,
    /** Identificador estable de la instalación, para servidores que lo piden. */
    val deviceId: String = "sonora",
)

data class SourceInfo(
    val name: String? = null,
    val description: String? = null,
    val owner: String? = null,
    val imageUrl: String? = null,
    val version: String? = null,
    /** Identificador que la propia fuente declara. */
    val identifier: String? = null,
)

/** Solo datos que la fuente declara; lo desconocido queda en null. */
data class AudioQuality(
    val format: String,
    val bitrateKbps: Int? = null,
    val sampleRate: Int? = null,
    val bitDepth: Int? = null,
    val sizeBytes: Long? = null,
)

data class RemoteTrack(
    val id: String,
    val title: String,
    val quality: AudioQuality,
    val artist: String? = null,
    val albumArtist: String? = null,
    val album: String? = null,
    val albumId: String? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val year: Int? = null,
    val genre: String? = null,
    val durationMs: Long? = null,
    val artworkRef: String? = null,
    /** Dato propio del adaptador para localizar el audio. Nunca contiene credenciales. */
    val locator: String? = null,
    val license: String? = null,
    /** Solo true si la fuente autoriza expresamente descargar este archivo. */
    val downloadable: Boolean = false,
)

data class TrackPage(val tracks: List<RemoteTrack>, val next: String? = null)

data class TrackRef(val id: String, val locator: String? = null)

/** Petición para obtener el audio. Puede llevar credenciales: no guardarla ni registrarla. */
data class MediaRequest(val url: String, val headers: Map<String, String> = emptyMap())
