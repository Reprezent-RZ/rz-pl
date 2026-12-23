package app.mpvnova.player.library
import org.junit.Assert.*
import org.junit.Test
class LibrarySyncCodecTest {
    @Test fun codeAndEncryptedRoundTrip(){
        val code=LibrarySyncCodec.newCode()
        assertTrue(LibrarySyncCodec.valid(code))
        val data="test-config-with-secret".toByteArray()
        val a=LibrarySyncCodec.encrypt(code,data)
        val b=LibrarySyncCodec.encrypt(code,data)
        assertFalse(a.contentEquals(b))
        assertArrayEquals(data,LibrarySyncCodec.decrypt(code,a))
        assertFalse(String(a).contains("test-config-with-secret"))
        assertTrue(runCatching{LibrarySyncCodec.decrypt(LibrarySyncCodec.newCode(),a)}.isFailure)
        a[a.lastIndex]=(a.last().toInt() xor 1).toByte()
        assertTrue(runCatching{LibrarySyncCodec.decrypt(code,a)}.isFailure)
    }
    @Test fun staleProgressCannotResurrectDeletion(){
        val before=mapOf("progress:film" to "20","setting:language" to "sk","collection:one" to "Harry")
        val remote=mapOf("setting:language" to "cs","collection:one" to "Harry")
        val local=before+("collection:two" to "Marvel")
        val merged=LibrarySyncCodec.merge(before,local,remote)
        assertFalse(merged.containsKey("progress:film"))
        assertEquals("cs",merged["setting:language"])
        assertEquals("Marvel",merged["collection:two"])
        assertEquals(emptyMap<String,String>(),LibrarySyncCodec.merge(mapOf("progress:film" to "40"),emptyMap(),mapOf("progress:film" to "60")))
    }
}
