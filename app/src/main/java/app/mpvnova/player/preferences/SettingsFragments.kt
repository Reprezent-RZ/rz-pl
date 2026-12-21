package app.mpvnova.player.preferences

import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.XmlRes
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.fragment.app.Fragment
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.Preference.SummaryProvider
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceManager
import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreferenceCompat
import androidx.recyclerview.widget.RecyclerView
import app.mpvnova.player.AppearanceTheme
import app.mpvnova.player.PREF_DPAD_UP_JUMPS_TO_TOP_CONTROLS
import app.mpvnova.player.PREF_TOP_ACTIONS_IN_PLAYERBAR
import app.mpvnova.player.PlayerUiCustomizationStore
import app.mpvnova.player.R
import app.mpvnova.player.SEEK_STEP_DEFAULT_SEC
import app.mpvnova.player.SEEK_STEP_MAX_SEC
import app.mpvnova.player.SEEK_STEP_MIN_SEC
import app.mpvnova.player.TvWeightedLinearLayoutManager
import app.mpvnova.player.UiFont
import app.mpvnova.player.UiScale
import app.mpvnova.player.openDocumentChooser

private object PreferenceFocusMemory {
    var pendingKey: String? = null

    fun consumeIfMatches(key: String): String? {
        val current = pendingKey ?: return null
        if (current != key) return null
        pendingKey = null
        return current
    }
}

interface SettingsHostNavigator {
    val settingsDepth: Int
    val hasSettingsBackTarget: Boolean
    val isSettingsPaneFocused: Boolean
    fun navigateSettingsBack(): Boolean
    fun returnFocusToRail()
    fun popSettingsSubScreen(): Boolean
}

internal fun Fragment.resetSettingsScrollbarThumb() {
    activity?.findViewById<View>(R.id.settingsScrollbarThumb)?.let { thumb ->
        app.mpvnova.player.TvScrollbars.resetThumb(thumb)
        thumb.scaleY = 1f
    }
}

abstract class StyledPreferenceFragment(
    @param:XmlRes private val preferencesRes: Int,
) : PreferenceFragmentCompat() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(preferencesRes, rootKey)
        styleCategoryHeaders()
        onPreferencesLoaded()
    }

    override fun onCreateLayoutManager(): RecyclerView.LayoutManager =
        TvWeightedLinearLayoutManager(requireContext())

    private fun styleCategoryHeaders() {
        val screen = preferenceScreen ?: return
        for (index in 0 until screen.preferenceCount) {
            (screen.getPreference(index) as? PreferenceCategory)?.layoutResource =
                R.layout.preference_category_header
        }
    }

    override fun onCreateAdapter(preferenceScreen: PreferenceScreen): RecyclerView.Adapter<*> =
        createStyledPreferenceAdapter(preferenceScreen)

    protected open fun onPreferencesLoaded() = Unit

    override fun onDisplayPreferenceDialog(preference: Preference) {
        when (preference) {
            is ListPreference -> showStyledListPreferenceDialog(preference)
            is EditTextPreference -> showStyledEditTextPreferenceDialog(preference)
            else -> super.onDisplayPreferenceDialog(preference)
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setDivider(null)
        setDividerHeight(0)
        configureStyledPreferenceListView()
    }

    override fun onDestroyView() {
        resetSettingsScrollbarThumb()
        super.onDestroyView()
    }

    protected fun restorePreferenceRowFocus(key: String) {
        val rv = listView ?: return
        val allowFocus = (activity as? SettingsHostNavigator)?.isSettingsPaneFocused ?: true
        if (!allowFocus) return
        rv.post {
            val adapter = rv.adapter as? StyledPreferenceAdapter ?: return@post
            val position = adapter.positionForKey(key)
            if (position == RecyclerView.NO_POSITION) return@post
            rv.scrollToPosition(position)
            rv.post {
                rv.findViewHolderForAdapterPosition(position)?.itemView?.requestFocus()
            }
        }
    }
}

class AppearancePreference : Fragment() {
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = inflater.inflate(R.layout.fragment_appearance, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        bindAppearancePreferences(view)
        UiFont.applyToViewTree(view)
        AppearanceTheme.applyTextPaletteToViewTree(view)
    }

    override fun onDestroyView() {
        resetSettingsScrollbarThumb()
        super.onDestroyView()
    }

    fun focusInitialTarget(): Boolean {
        val root = view ?: return false
        return focusAppearanceInitialTarget(root)
    }
}

class GeneralPreference : StyledPreferenceFragment(R.xml.pref_general) {
    override fun onPreferencesLoaded() {
        bindSeekStepPreference()
        findPreference<ListPreference>("rz_ui_language")?.apply {
            entries = arrayOf(getString(R.string.rz_system_language), "English", "Slovenčina", "Čeština")
            entryValues = arrayOf("", "en", "sk", "cs")
            value = AppCompatDelegate.getApplicationLocales().toLanguageTags().substringBefore(',')
            setOnPreferenceChangeListener { _, newValue ->
                AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(newValue.toString()))
                true
            }
        }
    }

    private fun bindSeekStepPreference() {
        val seekStepPref = findPreference<ListPreference>("seek_step_seconds") ?: return
        seekStepPref.summaryProvider = SummaryProvider<ListPreference> { pref ->
            seekStepSummary(pref.value)
        }
        seekStepPref.setOnPreferenceChangeListener { _, newValue ->
            if (newValue == "custom") {
                showCustomSeekStepDialog(seekStepPref)
                false
            } else {
                true
            }
        }
    }

    private fun seekStepSummary(value: String?): String {
        val seconds = value?.toIntOrNull()?.coerceIn(SEEK_STEP_MIN_SEC, SEEK_STEP_MAX_SEC)
            ?: SEEK_STEP_DEFAULT_SEC
        return getString(R.string.seek_step_seconds_value, seconds)
    }

    private fun showCustomSeekStepDialog(pref: ListPreference) {
        showSettingsInputDialog(
            title = getString(R.string.pref_seek_step_custom_title),
            message = getString(R.string.pref_seek_step_custom_message),
            initialValue = (pref.value?.toIntOrNull() ?: SEEK_STEP_DEFAULT_SEC).toString(),
            inputType = InputType.TYPE_CLASS_NUMBER,
        ) { value ->
            val seconds = value.toIntOrNull()
                ?.coerceIn(SEEK_STEP_MIN_SEC, SEEK_STEP_MAX_SEC)
                ?: SEEK_STEP_DEFAULT_SEC
            pref.value = seconds.toString()
        }
    }
}

class ScreensaverPreference : StyledPreferenceFragment(R.xml.pref_screensaver) {
    private val screensaverLogoPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            onScreensaverLogoPicked(uri)
        }

    override fun onPreferencesLoaded() {
        bindScreensaverPreferences { screensaverLogoPicker.launch(arrayOf("image/*")) }
    }

    // Route the mode/idle-time pickers through the app-styled choice dialog.
    override fun onDisplayPreferenceDialog(preference: Preference) {
        if (!handleScreensaverPreferenceDialog(preference)) {
            super.onDisplayPreferenceDialog(preference)
        }
    }
}

class VideoPreference : StyledPreferenceFragment(R.xml.pref_video) {
    private val videoPreferenceHelper = VideoPreferenceHelper(this)

    override fun onPreferencesLoaded() {
        videoPreferenceHelper.bindPreferences()
    }
}

class UIPreference : StyledPreferenceFragment(R.xml.pref_ui) {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val allowPaneFocus = (activity as? SettingsHostNavigator)?.isSettingsPaneFocused ?: true
        val pendingKey = PreferenceFocusMemory.consumeIfMatches(UiScale.PREF_KEY)
        if (pendingKey != null && allowPaneFocus) {
            restorePreferenceRowFocus(pendingKey)
        }
    }

    override fun onPreferencesLoaded() {
        bindUiScaleFocusMemory()
        bindTmdbPreferences()
        findPreference<Preference>("reset_player_ui_settings")?.setOnPreferenceClickListener {
            showSettingsConfirmationDialog(
                title = getString(R.string.pref_reset_player_ui_confirm_title),
                message = getString(R.string.pref_reset_player_ui_confirm_message),
                confirmText = getString(R.string.pref_reset_player_ui_confirm_action),
            ) {
                activity?.let(SupportActions::resetPlayerUiSettings)
            }
            true
        }
        bindTopControlsNavigation()
        bindSeekDisplayExclusivity()
    }

    private fun bindUiScaleFocusMemory() {
        findPreference<ListPreference>(UiScale.PREF_KEY)?.setOnPreferenceChangeListener { pref, newValue ->
            val changed = (pref as? ListPreference)?.value != newValue?.toString()
            val allowPaneFocus = (activity as? SettingsHostNavigator)?.isSettingsPaneFocused ?: true
            if (changed && allowPaneFocus) {
                PreferenceFocusMemory.pendingKey = UiScale.PREF_KEY
            }
            true
        }
    }

    private fun bindTopControlsNavigation() {
        val placement = findPreference<SwitchPreferenceCompat>(PREF_TOP_ACTIONS_IN_PLAYERBAR)
        val jump = findPreference<SwitchPreferenceCompat>(PREF_DPAD_UP_JUMPS_TO_TOP_CONTROLS)
        val preferences = PreferenceManager.getDefaultSharedPreferences(requireContext())

        fun sync(moveToPlayerBar: Boolean) {
            if (moveToPlayerBar) {
                jump?.isChecked = false
                preferences.edit()
                    .putBoolean(PREF_DPAD_UP_JUMPS_TO_TOP_CONTROLS, false)
                    .apply()
            }
            jump?.isEnabled = !moveToPlayerBar
        }

        sync(placement?.isChecked == true)
        placement?.setOnPreferenceChangeListener { _, newValue ->
            sync(newValue == true)
            true
        }
    }

    // The two seek-display options are mutually exclusive: turning one on greys out the other.
    private fun bindSeekDisplayExclusivity() {
        val hide = findPreference<SwitchPreferenceCompat>("hide_controls_while_seeking")
        val minimal = findPreference<SwitchPreferenceCompat>("minimal_seekbar_while_seeking")
        val minimalForced = !PlayerUiCustomizationStore.read(
            PreferenceManager.getDefaultSharedPreferences(requireContext()),
        ).seekbarVisible
        if (minimalForced) {
            hide?.isChecked = false
            minimal?.isChecked = true
        }
        hide?.isEnabled = minimal?.isChecked != true
        minimal?.isEnabled = !minimalForced && hide?.isChecked != true
        hide?.setOnPreferenceChangeListener { _, newValue ->
            minimal?.isEnabled = !minimalForced && newValue != true
            true
        }
        minimal?.setOnPreferenceChangeListener { _, newValue ->
            if (minimalForced && newValue != true) return@setOnPreferenceChangeListener false
            hide?.isEnabled = newValue != true
            true
        }
    }
}

class AudioPreference : StyledPreferenceFragment(R.xml.pref_rz_audio) {
    override fun onPreferencesLoaded() {
        bindRzLanguageOrder("audio", app.mpvnova.player.RememberedTrackKind.AUDIO)
    }
}

class SubtitlesPreference : StyledPreferenceFragment(R.xml.pref_rz_subtitles) {
    override fun onPreferencesLoaded() {
        bindRzLanguageOrder("subtitle", app.mpvnova.player.RememberedTrackKind.SUBTITLE)
        findPreference<Preference>("rz_sub_appearance")?.setOnPreferenceClickListener {
            app.mpvnova.player.showSubtitleAppearanceSettings(requireContext())
            true
        }
    }
}

private fun PreferenceFragmentCompat.bindRzLanguageOrder(
    kind: String,
    trackKind: app.mpvnova.player.RememberedTrackKind,
) {
    val primary = findPreference<ListPreference>("rz_${kind}_language_primary") ?: return
    val fallback = findPreference<ListPreference>("rz_${kind}_language_fallback") ?: return
    val prefs = PreferenceManager.getDefaultSharedPreferences(requireContext())
    val key = "default_${kind}_language"
    val auto = app.mpvnova.player.RZ_LANGUAGE_AUTO
    val old = prefs.getString(key, "eng").orEmpty()
    var order = app.mpvnova.player.rzLanguageOrder(old)
    val locale = androidx.core.os.ConfigurationCompat.getLocales(resources.configuration)[0]
        ?: java.util.Locale.getDefault()
    val choices = (app.mpvnova.player.rzLanguageChoices(locale) +
        order.map { it to java.util.Locale(it).getDisplayLanguage(locale) }).distinctBy { it.first }

    fun sync() {
        val first = order.getOrNull(0) ?: auto
        val second = order.getOrNull(1) ?: auto
        primary.entries = (listOf(getString(R.string.rz_language_automatic)) + choices.map { it.second }).toTypedArray()
        primary.entryValues = (listOf(auto) + choices.map { it.first }).toTypedArray()
        val remaining = choices.filter { it.first != first }
        fallback.entries = (listOf(getString(R.string.rz_language_no_fallback)) + remaining.map { it.second }).toTypedArray()
        fallback.entryValues = (listOf(auto) + remaining.map { it.first }).toTypedArray()
        primary.value = first
        fallback.value = second
        fallback.isEnabled = first != auto
    }

    fun save(next: List<String>) {
        if (order != next) {
            app.mpvnova.player.clearTrackMemory(prefs, trackKind, clearSeriesDelays = false)
            order = next
            prefs.edit().putString(key, order.joinToString(",")).apply()
        }
        sync()
    }

    // Migrate old combinations without resetting a previously remembered manual track.
    if (old != order.joinToString(",")) prefs.edit().putString(key, order.joinToString(",")).apply()
    sync()
    primary.setOnPreferenceChangeListener { _, value ->
        val first = value.toString()
        val oldFirst = order.getOrNull(0) ?: auto
        val oldSecond = order.getOrNull(1) ?: auto
        save(app.mpvnova.player.rzLanguageSelection(first, if (first == oldSecond) oldFirst else oldSecond))
        false // Both rows were updated atomically by sync().
    }
    fallback.setOnPreferenceChangeListener { _, value ->
        save(app.mpvnova.player.rzLanguageSelection(order.getOrNull(0) ?: auto, value.toString()))
        false
    }
}

class DeveloperPreference : StyledPreferenceFragment(R.xml.pref_developer)

class AdvancePreference : StyledPreferenceFragment(R.xml.pref_advanced) {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        migrateAdvancePreferences()
        super.onCreatePreferences(savedInstanceState, rootKey)
    }

    override fun onDisplayPreferenceDialog(preference: Preference) {
        if (!handleAdvancePreferenceDialog(preference)) {
            super.onDisplayPreferenceDialog(preference)
        }
    }

    override fun onPreferencesLoaded() {
        bindAdvancePreferences()
    }
}

class DiagnosticsPreference : StyledPreferenceFragment(R.xml.pref_rz_diagnostics) {
    override fun onPreferencesLoaded() {
        findPreference<Preference>("copy_debug_info")?.setOnPreferenceClickListener {
            activity?.let(SupportActions::copyDebugInfo)
            true
        }
        findPreference<Preference>("export_config_bundle")?.setOnPreferenceClickListener {
            activity?.let(SupportActions::exportConfigBundle)
            true
        }
    }
}

class SupportPreference : StyledPreferenceFragment(R.xml.pref_support) {
    private val backupImporter =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val uri = result.data?.data.takeIf { result.resultCode == AppCompatActivity.RESULT_OK }
            if (uri != null) activity?.let { FullBackupActions.confirmImport(it, uri) }
        }

    override fun onPreferencesLoaded() {
        findPreference<Preference>("copy_debug_info")?.setOnPreferenceClickListener {
            activity?.let(SupportActions::copyDebugInfo)
            true
        }
        findPreference<Preference>("export_config_bundle")?.setOnPreferenceClickListener {
            activity?.let(SupportActions::exportConfigBundle)
            true
        }
        findPreference<Preference>("export_full_backup")?.setOnPreferenceClickListener {
            activity?.let(FullBackupActions::exportWithDestinationFlow)
            true
        }
        findPreference<Preference>("import_full_backup")?.setOnPreferenceClickListener {
            activity?.let { host ->
                backupImporter.launch(
                    openDocumentChooser(
                        host,
                        arrayOf(FullBackupActions.MIME_TYPE, "application/octet-stream"),
                    ),
                )
            }
            true
        }
        findPreference<Preference>("open_source_licenses")?.setOnPreferenceClickListener {
            activity?.showOpenSourceLicensesDialog()
            true
        }
        findPreference<Preference>("privacy_summary")?.setOnPreferenceClickListener {
            activity?.showPrivacySummaryDialog()
            true
        }
    }

    companion object {
        fun handleSupportExportPermissionResult(
            requestCode: Int,
            grantResults: IntArray,
        ) = app.mpvnova.player.preferences.handleSupportExportPermissionResult(
            requestCode,
            grantResults,
        )

        fun clearPendingSupportExportFlow() =
            app.mpvnova.player.preferences.clearPendingSupportExportFlow()
    }
}
