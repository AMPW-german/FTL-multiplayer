package xyz.znix.xftl.coop.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CoopMusicTimelineTest {
    private val tracks = listOf(
        CoopMusicTimeline.Track("first", 10f),
        CoopMusicTimeline.Track("second", 5f),
    )

    @Test
    fun selectsTracksByPlaylistElapsedTime() {
        assertEquals("first", CoopMusicTimeline.trackAt(tracks, 0f))
        assertEquals("first", CoopMusicTimeline.trackAt(tracks, 9.99f))
        assertEquals("second", CoopMusicTimeline.trackAt(tracks, 10f))
        assertEquals("second", CoopMusicTimeline.trackAt(tracks, 14.99f))
    }

    @Test
    fun wrapsAtEndOfPlaylist() {
        assertEquals("first", CoopMusicTimeline.trackAt(tracks, 15f))
        assertEquals("second", CoopMusicTimeline.trackAt(tracks, 25f))
        assertEquals("first", CoopMusicTimeline.trackAt(tracks, 30f))
    }

    @Test
    fun handlesEmptyAndZeroLengthPlaylists() {
        assertNull(CoopMusicTimeline.trackAt(emptyList(), 3f))
        assertEquals("first", CoopMusicTimeline.trackAt(listOf(CoopMusicTimeline.Track("first", 0f)), 3f))
    }
}
