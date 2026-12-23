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
    @Test fun folderIsAuthoritativeForEpisodeTitles() {
        val a=LibraryNaming.parse("Hra o trony 01x01 Winter is Coming.mkv","Hry o tróny/Séria 1/Hra o trony 01x01 Winter is Coming.mkv",true)
        val b=LibraryNaming.parse("Kralovska cesta.mkv","Hry o tróny/Séria 1/Kralovska cesta.mkv",true)
        assertEquals("Hry o tróny",a.title)
        assertEquals(a.key,b.key)
        assertEquals(1,a.season)
        assertEquals(1,a.episode)
        val direct=LibraryNaming.parse("02x03 - something.mkv","02x03 - something.mkv",true,"Hry o tróny")
        assertEquals(a.key,direct.key)
        assertEquals(2,direct.season)
        assertEquals(3,direct.episode)
    }
    @Test fun mixedCollectionFolders(){
        val movie=LibraryNaming.parse("Harry.Potter.2001.mkv","Harry Potter Kolekcia/Harry.Potter.2001.mkv",false)
        val show=LibraryNaming.parse("S01E01.mkv","Harry Potter Collection/Show/Season 1/S01E01.mkv",true)
        assertEquals("Harry Potter",movie.collection)
        assertEquals(movie.collection,show.collection)
        assertEquals("Show",show.title)
    }
    @Test fun excludesSamplesAndNonVideos() {
        assertTrue(LibraryNaming.video("Film.MKV"))
        assertFalse(LibraryNaming.video("Film.sample.mkv"))
        assertFalse(LibraryNaming.video("Film.srt"))
        assertEquals("1917",LibraryNaming.parse("1917.1080p.mkv","1917.1080p.mkv",false).title)
    }
}
