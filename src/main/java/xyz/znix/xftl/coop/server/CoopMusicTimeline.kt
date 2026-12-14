package xyz.znix.xftl.coop.server

/** Deterministic sector-playlist progression for server-authoritative co-op music. */
object CoopMusicTimeline {
    data class Track(val title: String, val durationSeconds: Float)

    fun trackAt(tracks: List<Track>, elapsedSeconds: Float): String? {
        if (tracks.isEmpty())
            return null

        val cycle = tracks.sumOf { it.durationSeconds.coerceAtLeast(0f).toDouble() }.toFloat()
        if (cycle <= 0f)
            return tracks.first().title

        var position = elapsedSeconds.coerceAtLeast(0f) % cycle
        for (track in tracks) {
            val duration = track.durationSeconds.coerceAtLeast(0f)
            if (position < duration)
                return track.title
            position -= duration
        }
        return tracks.last().title
    }
}
