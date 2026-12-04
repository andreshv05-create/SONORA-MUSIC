package app.sonora.media.playback

data class QueueItem(
    val id: String,
    val title: String,
    val artist: String?,
    val artPath: String?,
)

enum class Repeat { OFF, ALL, ONE;
    fun next(): Repeat = entries[(ordinal + 1) % entries.size]
}

data class PlayerState(
    val queue: List<QueueItem> = emptyList(),
    val index: Int = 0,
    val isPlaying: Boolean = false,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    val repeat: Repeat = Repeat.OFF,
    val error: PlaybackProblem? = null,
) {
    val current: QueueItem? get() = queue.getOrNull(index)
}

enum class PlaybackProblem { UNSUPPORTED_FORMAT, CANNOT_PLAY }
