package app.mpvnova.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.util.Locale

class RzLanguageOrderTest {
    @Test fun oldPreferenceKeepsOnlyTwoDistinctLanguages() {
        assertEquals(listOf("slk", "ces"), rzLanguageOrder("slo,sk,cze,eng"))
        assertEquals(listOf("eng", "deu"), rzLanguageOrder("en,ger,fr"))
    }

    @Test fun automaticAndDuplicateSelections() {
        assertEquals(emptyList<String>(), rzLanguageSelection("auto", "ces"))
        assertEquals(listOf("slk"), rzLanguageSelection("slk", "auto"))
        assertEquals(listOf("slk"), rzLanguageSelection("slk", "slo"))
        assertEquals(listOf("ces", "slk"), rzLanguageSelection("ces", "slk"))
    }

    @Test fun menuStartsWithCommonLanguagesAndHasUniqueCodes() {
        val choices = rzLanguageChoices(Locale("sk"))
        assertEquals(listOf("slk", "ces", "eng"), choices.take(3).map { it.first })
        assertEquals(choices.size, choices.map { it.first }.distinct().size)
        assertFalse(choices.any { it.second.isBlank() })
    }
}
