package app.sonora.provider.subsonic

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/** Invitación para compartir un servidor. Por diseño no transporta usuario ni contraseña. */
data class Invite(val url: String, val name: String, val owner: String) {
    fun toLink(): String = "sonora://invite?url=${encode(url)}&name=${encode(name)}&owner=${encode(owner)}"

    companion object {
        fun parse(text: String): Invite? {
            val link = text.split(Regex("\\s+")).firstOrNull { it.startsWith("sonora://invite?") } ?: return null
            return runCatching {
                val values = URI(link).rawQuery.split('&').associate {
                    it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
                }
                // Solo https o http; HTTP sigue exigiendo el permiso explícito del usuario.
                val url = values.getValue("url")
                require(url.startsWith("https://") || url.startsWith("http://"))
                require(URI(url).rawUserInfo == null && URI(url).rawQuery == null)
                Invite(url, values["name"].orEmpty().take(80), values["owner"].orEmpty().take(80))
            }.getOrNull()
        }

        private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
    }
}
