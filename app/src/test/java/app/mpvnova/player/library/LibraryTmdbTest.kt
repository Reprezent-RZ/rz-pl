package app.mpvnova.player.library
import org.junit.Assert.*
import org.junit.Test
class LibraryTmdbTest {
    @Test fun languageOrder(){
        val items=listOf(LibraryTmdb.Poster("/en.jpg","en",9.9,10),LibraryTmdb.Poster("/sk.jpg","sk",1.0,1),LibraryTmdb.Poster("/cs.jpg","cs",1.0,1),LibraryTmdb.Poster("/blank.jpg",null,9.0,1),LibraryTmdb.Poster("/fr.jpg","fr",9.0,1))
        assertEquals(listOf("/cs.jpg","/sk.jpg","/en.jpg","/blank.jpg"),LibraryTmdb.rankPosters(items,"cs","sk").map{it.path})
        assertEquals(listOf("/en.jpg","/sk.jpg","/blank.jpg"),LibraryTmdb.rankPosters(items,"en","sk").map{it.path})
    }
}
