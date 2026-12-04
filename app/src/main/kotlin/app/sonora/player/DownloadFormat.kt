package app.sonora.player

import java.util.Locale

fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> String.format(Locale.ROOT, "%.2f GB", bytes / 1_000_000_000.0)
    bytes >= 1_000_000 -> String.format(Locale.ROOT, "%.1f MB", bytes / 1_000_000.0)
    else -> "${bytes / 1000} KB"
}

/** Null cuando no hay datos para estimar. */
fun secondsLeft(bytes: Long, total: Long, speed: Long): Long? =
    if (speed <= 0 || total <= 0 || bytes > total) null else (total - bytes + speed - 1) / speed
