package app.mpvnova.player.preferences

import androidx.preference.ListPreference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceManager
import app.mpvnova.player.R
import app.mpvnova.player.subtitleLanguageMatches
import java.util.Locale

// The two controls are only a view of the existing ordered mpv language preference.
internal fun PreferenceFragmentCompat.bindRzLanguageChoices(key: String) {
    val primary = findPreference<ListPreference>("${key}_primary_choice") ?: return
    val secondary = findPreference<ListPreference>("${key}_secondary_choice") ?: return
    val context = requireContext()
    val prefs = PreferenceManager.getDefaultSharedPreferences(context)
    val uiLocale = resources.configuration.locales[0]
    val common = listOf("sk", "cs", "en", "de", "pl", "hu", "fr", "es", "it", "uk")
    val languages = (common + Locale.getISOLanguages().sortedBy {
        Locale.forLanguageTag(it).getDisplayLanguage(uiLocale)
    }).distinct().mapNotNull { code ->
        val locale = Locale.forLanguageTag(code)
        val iso = runCatching { locale.isO3Language }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: return@mapNotNull null
        iso to locale.getDisplayLanguage(uiLocale).replaceFirstChar { it.titlecase(uiLocale) }
    }.distinctBy { it.first }

    fun stored() = prefs.getString(key, "eng").orEmpty().split(',')
        .map { it.trim() }.filter { it.isNotEmpty() }

    fun matches(a: String, b: String) = a == b || subtitleLanguageMatches(a, b)
    fun configure(pref: ListPreference, selected: String, other: String, emptyRes: Int) {
        val options = languages.map { (code, name) ->
            // Preserve legacy spellings (including ISO bibliographic codes) when unchanged.
            (if (matches(code, selected)) selected else code) to name
        }.filter { (code, _) -> other.isEmpty() || !matches(code, other) }.toMutableList()
        if (selected.isNotEmpty() && options.none { it.first == selected })
            options.add(0, selected to selected)
        val entries = listOf("" to getString(emptyRes)) + options
        pref.isPersistent = false
        pref.entries = entries.map { it.second }.toTypedArray()
        pref.entryValues = entries.map { it.first }.toTypedArray()
        pref.value = selected
    }
    fun refresh() {
        val current = stored()
        val first = current.getOrNull(0).orEmpty()
        val second = current.getOrNull(1).orEmpty()
        configure(primary, first, second, R.string.rz_language_auto)
        configure(secondary, second, first, R.string.rz_language_none)
        secondary.isEnabled = first.isNotEmpty()
    }
    fun change(index: Int, value: String): Boolean {
        val current = stored()
        val first = if (index == 0) value else current.getOrNull(0).orEmpty()
        val second = if (index == 1) value else current.getOrNull(1).orEmpty()
        val updated = if (first.isEmpty()) emptyList() else
            listOf(first, second).filter { it.isNotEmpty() }
                .fold(mutableListOf<String>()) { acc, item ->
                    if (acc.none { matches(it, item) }) acc.add(item)
                    acc
                }
        prefs.edit().putString(key, updated.joinToString(",")).apply()
        refresh()
        // The canonical value and both displayed choices were updated together.
        return false
    }
    primary.setOnPreferenceChangeListener { _, value -> change(0, value.toString()) }
    secondary.setOnPreferenceChangeListener { _, value -> change(1, value.toString()) }
    refresh()
}
