package app.mpvnova.player.library

import org.junit.Assert.*
import org.junit.Test

class LibraryNamingTest {
    @Test fun movieVersions() {
        val a = LibraryNaming.parse("Interstellar.2014.1080p.BluRay.mkv", "Interstellar.2014.1080p.BluRay.mkv", false)
        val b = LibraryNaming.parse("Interstellar (2014) 2160p REMUX.mp4", "Interstellar (2014) 2160p REMUX.mp4", false)
        assertEquals("Interstellar", a.title)
        assertEquals(2014, a.year)
        assertEquals(a.key, b.key)
    }
    @Test fun episodesGroup() {
        val a = LibraryNaming.parse("The.Office.S02E03.1080p.mkv", "The.Office.S02E03.1080p.mkv", true)
        val b = LibraryNaming.parse("The.Office.S01E05.mkv", "The.Office.S01E05.mkv", true)
        assertEquals(a.key,b.key)
        assertEquals(2,a.season)
        assertEquals(3,a.episode)
        val c = LibraryNaming.parse("E04.mkv", "The Office/Season 2/E04.mkv", true)
        assertEquals(a.key,c.key)
        assertEquals(4,c.episode)
    }
    @Test fun excludesSamplesAndNonVideos() {
        assertTrue(LibraryNaming.video("Film.MKV"))
        assertFalse(LibraryNaming.video("Film.sample.mkv"))
        assertFalse(LibraryNaming.video("Film.srt"))
        assertEquals("1917",LibraryNaming.parse("1917.1080p.mkv","1917.1080p.mkv",false).title)
    }
}
