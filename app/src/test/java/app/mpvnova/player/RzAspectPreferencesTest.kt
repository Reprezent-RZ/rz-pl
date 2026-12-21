package app.mpvnova.player

import org.junit.Assert.assertEquals
import org.junit.Test

class RzAspectPreferencesTest {
    @Test fun originalIsDefault() {
        assertEquals("-1", resolveRzDefaultAspect(null, "4:3", null))
        assertEquals("-1", resolveRzDefaultAspect("invalid", "4:3", null))
    }

    @Test fun fixedAndLastChoice() {
        assertEquals("16:9", resolveRzDefaultAspect("16:9", "4:3", null))
        assertEquals("fill", resolveRzDefaultAspect("last", "fill", null))
        assertEquals("-1", resolveRzDefaultAspect("last", null, null))
        assertEquals("4:3", resolveRzDefaultAspect("4:3", "fill", "invalid"))
    }

    @Test fun explicitSeriesChoiceTakesPrecedence() {
        assertEquals("fill", resolveRzDefaultAspect("-1", "4:3", "fill"))
    }

    @Test fun establishedCycleIsUnchanged() {
        assertEquals(listOf("panscan", "16:9", "4:3", "fill", "-1"), RZ_ASPECT_CYCLE.map(::nextRzAspect))
        assertEquals("-1", nextRzAspect("16:10"))
    }

    @Test fun directSurfaceFitsOrCropsWithoutChangingTransport() {
        val original = rzDirectAspectScale("-1", 2.35, 1920, 1080)
        assertEquals(1f, original.first, 0.0001f)
        assertEquals(1f, original.second, 0.0001f)
        val zoom = rzDirectAspectScale("panscan", 2.35, 1920, 1080)
        assertEquals((2.35 / (1920.0 / 1080)).toFloat(), zoom.first, 0.0001f)
        assertEquals(1f, zoom.second, 0.0001f)
        assertEquals(1f to 1f, rzDirectAspectScale("fill", 2.35, 1920, 1080))
        assertEquals(1f to 1f, rzDirectAspectScale("-1", 0.0, 1920, 1080))
        assertEquals(1f to 1f, rzDirectAspectScale("panscan", Double.NaN, 1920, 1080))
        assertEquals(1f to 1f, rzDirectAspectScale("panscan", 2.35, 0, 1080))
        val zoomOtherVideo = rzDirectAspectScale("panscan", 16.0 / 9.0, 1920, 1080)
        assertEquals(1f, zoomOtherVideo.first, 0.0001f)
        assertEquals(1f, zoomOtherVideo.second, 0.0001f)
        val zoomOtherDisplay = rzDirectAspectScale("panscan", 2.35, 1280, 800)
        assertEquals((2.35 / (1280.0 / 800.0)).toFloat(), zoomOtherDisplay.first, 0.0001f)
    }
}
