package app.mpvnova.player

import org.junit.Assert.*
import org.junit.Test

class RzSubtitleFrameTest {
    @Test fun viewportTracksDeviceAndDirectScale() {
        assertEquals(RzSubtitleViewport(1280, 720, 0, 0), rzSubtitleViewport(1920, 1080, 1f, 1f))
        assertEquals(RzSubtitleViewport(1280, 720, 0, 180), rzSubtitleViewport(1920, 1080, 1f, .5f))
        assertEquals(RzSubtitleViewport(720, 1280, -180, 0), rzSubtitleViewport(1080, 1920, 1.5f, 1f))
        assertNull(rzSubtitleViewport(0, 720, 1f, 1f))
    }

    @Test fun validatesClearAndPixelPayloads() {
        val v = RzSubtitleViewport(1280, 720, 0, 0)
        assertTrue(parseRzSubtitleFrame("9:0:0:0:0:", v)!!.isClear)
        assertEquals("AAECAw==", parseRzSubtitleFrame("10:10:20:1:1:AAECAw==", v)!!.pixels)
        assertNull(parseRzSubtitleFrame("10:1280:0:1:1:AAECAw==", v))
        assertNull(parseRzSubtitleFrame("10:0:0:1:1:bad", v))
        assertNull(parseRzSubtitleFrame("10:0:0:1:0:", v))
    }
}
