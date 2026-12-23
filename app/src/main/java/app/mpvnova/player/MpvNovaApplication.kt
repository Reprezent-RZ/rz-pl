package app.mpvnova.player

import android.app.Application
import android.content.pm.PackageManager
import android.content.res.Configuration
import java.io.File
import androidx.preference.PreferenceManager.getDefaultSharedPreferences

/**
 * Process-wide setup. Diagnostics are wired here so they're alive before any
 * activity runs and stay alive across the whole process lifetime:
 *
 *   - [MpvLogRingBuffer]: collects mpv log lines for the support bundle
 *     and crash reports.
 *   - [CrashReporter]: catches uncaught exceptions on any thread and
 *     writes a one-shot report file the user can ship to us via the
 *     support-bundle export.
 *
 * Preference migrations run before activities can read settings. Disk writes
 * are asynchronous; nothing here touches the network.
 */
internal class MpvNovaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this)
        MpvLogRingBuffer.install(this)
        val prefs = getDefaultSharedPreferences(this).apply {
            migrateRetiredPreferences()
            migratePreferredSubtitleOptIn()
            migrateRzModernAppearance()
        }
        // RZ: apply the verified direct rendering profile only on a fresh TV installation.
        val isTv = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
            (resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION
        if (isTv && !prefs.getBoolean("rz_tv_profile_initialized", false)) {
            val config = File(filesDir, "mpv.conf")
            if (!config.exists()) {
                runCatching {
                    config.writeText("hwdec=mediacodec\nvo=mediacodec_embed\n")
                    prefs.edit().putBoolean("decoder_auto_fallback", false)
                        .putString("preferred_decoder_mode", MPVView.DECODER_MODE_MPV_CONF)
                        .putBoolean("rz_tv_profile_initialized", true).commit()
                }
            } else {
                prefs.edit().putBoolean("rz_tv_profile_initialized", true).apply()
            }
        }
        val appContext = applicationContext
        Thread(
            {
                Utils.copyAssets(appContext)
                ensureNativeLibrariesLoaded()
                createBackgroundPlaybackNotificationChannel(appContext)
                runCatching {
                    if (prefs.getBoolean(TmdbSettings.ENABLED, false)) {
                        TmdbSettings.token(appContext)
                    }
                }
                runCatching {
                    OpenSubtitlesSettings.isAvailable(appContext)
                }
            },
            "mpvNova-startup-warm",
        ).apply {
            isDaemon = true
            start()
        }
    }
}
