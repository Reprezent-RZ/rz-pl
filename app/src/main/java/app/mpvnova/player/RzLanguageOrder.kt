package app.mpvnova.player

import java.util.Locale
import java.util.MissingResourceException

internal const val RZ_LANGUAGE_AUTO = "auto"

internal fun rzLanguageOrder(value: String): List<String> =
    value.split(',').map(::subtitleLanguageCode)
        .filter { it.length == 3 && it.all { c -> c in 'a'..'z' } && it != "und" }
        .distinct().take(2)

internal fun rzLanguageSelection(primary: String, fallback: String): List<String> =
    if (primary == RZ_LANGUAGE_AUTO) emptyList() else rzLanguageOrder("$primary,$fallback")

internal fun rzLanguageChoices(locale: Locale): List<Pair<String, String>> {
    val common = listOf("slk", "ces", "eng", "deu", "pol", "hun", "fra", "spa", "ita", "ukr", "rus")
    val languages = Locale.getISOLanguages().mapNotNull { code ->
        val language = Locale(code)
        val iso = subtitleLanguageCode(code)
        if (iso.length != 3) null else iso to language.getDisplayLanguage(locale)
    }.distinctBy { it.first }
    val collator = java.text.Collator.getInstance(locale)
    return common.mapNotNull { code -> languages.firstOrNull { it.first == code } } +
        languages.filter { it.first !in common }.sortedWith { a, b -> collator.compare(a.second, b.second) }
}

internal fun subtitleLanguageCode(value: String): String {
    val code = value.trim().lowercase(Locale.ROOT).substringBefore('-').substringBefore('_')
    val language = SUBTITLE_LANGUAGE_ALIASES[code] ?: code
    return try {
        Locale.forLanguageTag(language).isO3Language.ifEmpty { language }
    } catch (_: MissingResourceException) {
        language
    }
}

private val SUBTITLE_LANGUAGE_ALIASES = mapOf(
    "english" to "eng", "japanese" to "jpn", "german" to "deu", "french" to "fra",
    "alb" to "sqi", "arm" to "hye", "baq" to "eus", "bur" to "mya", "chi" to "zho",
    "cze" to "ces", "dut" to "nld", "fre" to "fra", "geo" to "kat", "ger" to "deu",
    "gre" to "ell", "ice" to "isl", "mac" to "mkd", "mao" to "mri", "may" to "msa",
    "per" to "fas", "rum" to "ron", "slo" to "slk", "tib" to "bod", "wel" to "cym",
)
