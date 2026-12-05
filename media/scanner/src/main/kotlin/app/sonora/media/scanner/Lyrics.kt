package app.sonora.media.scanner

data class LyricLine(
    /** Null cuando el archivo no trae tiempos. */
    val timeMs: Long?,
    val text: String,
)

/** Formato LRC: líneas «[mm:ss.xx]texto», con varias marcas por línea y «[offset:ms]» opcionales. */
object Lrc {
    private val TIME = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]""")
    private val TAG = Regex("""^\[[a-zA-Z#]+:.*\]$""")
    private val OFFSET = Regex("""^\[offset:\s*([+-]?\d+)\s*\]$""", RegexOption.IGNORE_CASE)

    fun parse(content: String): List<LyricLine> {
        val lines = content.removePrefix("\uFEFF").lines().map { it.trim() }
        // Un desplazamiento positivo adelanta la letra.
        val offset = lines.firstNotNullOfOrNull { OFFSET.find(it)?.groupValues?.get(1)?.toLongOrNull() } ?: 0L
        val timed = mutableListOf<LyricLine>()
        for (line in lines) {
            val marks = mutableListOf<Long>()
            var rest = line
            while (true) {
                val match = TIME.find(rest)?.takeIf { it.range.first == 0 } ?: break
                val (minutes, seconds, fraction) = match.destructured
                val millis = fraction.padEnd(3, '0').toLong()
                marks += minutes.toLong() * 60_000 + seconds.toLong() * 1_000 + millis
                rest = rest.substring(match.range.last + 1).trimStart()
            }
            marks.forEach { timed += LyricLine((it - offset).coerceAtLeast(0), rest) }
        }
        if (timed.isNotEmpty()) return timed.sortedBy { it.timeMs }
        return lines.filter { it.isNotEmpty() && !TAG.matches(it) }.map { LyricLine(null, it) }
    }

    /** Índice de la línea que suena; -1 antes de la primera o sin tiempos. */
    fun activeLine(lines: List<LyricLine>, positionMs: Long): Int =
        lines.indexOfLast { line -> line.timeMs != null && line.timeMs <= positionMs }
}
