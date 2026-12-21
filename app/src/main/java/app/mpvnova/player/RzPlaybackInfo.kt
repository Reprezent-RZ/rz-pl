package app.mpvnova.player

import androidx.appcompat.app.AlertDialog
import java.util.Locale

internal fun MPVActivity.showRzPlaybackInfo() {
    val unknown = getString(R.string.rz_info_unknown)
    fun property(name: String): String = mpvGetPropertyString(name)?.takeIf { it.isNotBlank() } ?: unknown
    fun number(name: String, unit: String, divisor: Double = 1.0): String =
        mpvGetPropertyDouble(name)?.takeIf { it.isFinite() && it >= 0.0 }
            ?.let { String.format(Locale.getDefault(), "%.2f %s", it / divisor, unit) } ?: unknown
    val width = mpvGetPropertyInt("video-params/w")
    val height = mpvGetPropertyInt("video-params/h")
    val resolution = if (width != null && height != null && width > 0 && height > 0) "$width × $height" else unknown
    val hwdec = mpvGetPropertyString("hwdec-current")
    val source = if (playbackSession.currentResumeSource?.startsWith("rzarchive://") == true) {
        val format = intent.getStringExtra("rz_archive_format")
        val count = intent.getIntExtra("rz_archive_parts", 0)
        if (format != null && format in listOf("rar5-store", "rar4-store", "7z-aes-store", "zip-aes-store", "raw-store") && count in 1..512)
            getString(R.string.rz_info_archive_parts, format, count)
        else getString(R.string.rz_info_archive)
    } else if (isNetworkStreamPath(currentMpvPath())) getString(R.string.rz_info_network)
    else getString(R.string.rz_info_local)
    val values = listOf(
        R.string.rz_info_resolution to resolution,
        R.string.rz_info_video to property("video-codec"),
        R.string.rz_info_fps to number("container-fps", "FPS"),
        R.string.rz_info_audio to property("audio-codec-name"),
        R.string.rz_info_channels to property("audio-params/channels"),
        R.string.rz_info_decoder to (when (hwdec) {
            "no" -> getString(R.string.rz_info_software)
            null, "" -> unknown
            else -> hwdec
        }),
        R.string.rz_info_output to property("current-vo"),
        R.string.rz_info_source to source,
        R.string.rz_info_bitrate to number("video-bitrate", "Mb/s", 1_000_000.0),
        R.string.rz_info_buffer to number("demuxer-cache-duration", "s"),
        R.string.rz_info_dropped to property("frame-drop-count"),
    )
    val restore = keepPlaybackForDialog()
    val dialog = AlertDialog.Builder(this)
        .setTitle(R.string.rz_info_title)
        .setMessage(values.joinToString("\n") { (label, value) -> "${getString(label)}: $value" })
        .setPositiveButton(R.string.dialog_ok, null)
        .setOnDismissListener { restore(); reopenDrawerIfPending() }
        .create()
    showPlayerDialog(dialog)
}
