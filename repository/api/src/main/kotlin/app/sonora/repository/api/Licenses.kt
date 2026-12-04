package app.sonora.repository.api

/** Licencias que por sí solas permiten guardar una copia: Creative Commons y dominio público. */
object Licenses {
    private val ADDRESS = Regex("""https?://(www\.)?creativecommons\.org/(licenses|publicdomain)/.+""", RegexOption.IGNORE_CASE)
    private val NAME = Regex("""(CC0(-1\.0)?|CC-BY(-NC)?(-SA|-ND)?(-\d\.\d)?)""", RegexOption.IGNORE_CASE)

    fun allowsCopy(license: String?): Boolean {
        val text = license?.trim() ?: return false
        return ADDRESS.matches(text) || NAME.matches(text)
    }
}
