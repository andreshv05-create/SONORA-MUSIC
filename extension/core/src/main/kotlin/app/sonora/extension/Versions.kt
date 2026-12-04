package app.sonora.extension

/** Versiones de puntos (`1`, `1.2`, `1.2.3`), con sufijo opcional `-beta` que va antes de la definitiva. */
object Versions {
    private val FORMAT = Regex("""v?(\d{1,9}(?:\.\d{1,9}){0,3})(-[0-9A-Za-z.-]{1,40})?""")

    fun valid(version: String): Boolean = FORMAT.matches(version)

    /** Negativo si [first] es anterior. Null si alguna no es una versión. */
    fun compare(first: String, second: String): Int? {
        val a = FORMAT.matchEntire(first) ?: return null
        val b = FORMAT.matchEntire(second) ?: return null
        val left = a.groupValues[1].split('.').map { it.toInt() }
        val right = b.groupValues[1].split('.').map { it.toInt() }
        for (index in 0 until maxOf(left.size, right.size)) {
            val difference = left.getOrElse(index) { 0 }.compareTo(right.getOrElse(index) { 0 })
            if (difference != 0) return difference
        }
        val suffixA = a.groupValues[2]
        val suffixB = b.groupValues[2]
        return when {
            suffixA == suffixB -> 0
            suffixA.isEmpty() -> 1
            suffixB.isEmpty() -> -1
            else -> suffixA.compareTo(suffixB)
        }
    }

    fun isUpdate(installed: String, offered: String): Boolean = (compare(offered, installed) ?: 0) > 0
}
