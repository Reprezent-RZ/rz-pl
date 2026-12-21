package app.mpvnova.player

internal const val PREF_RZ_DEFAULT_ASPECT = "rz_default_aspect"
internal const val PREF_RZ_LAST_ASPECT = "rz_last_aspect"
internal const val RZ_ASPECT_ORIGINAL = "-1"
internal const val RZ_ASPECT_LAST = "last"
internal val RZ_ASPECT_CHOICES = listOf("-1", "panscan", "16:9", "16:10", "4:3", "2.35", "fill")
internal val RZ_ASPECT_CYCLE = listOf("-1", "panscan", "16:9", "4:3", "fill")

internal fun resolveRzDefaultAspect(default: String?, last: String?, series: String?): String =
    series?.takeIf { it in RZ_ASPECT_CHOICES }
        ?: (if (default == RZ_ASPECT_LAST) last else default)
            ?.takeIf { it in RZ_ASPECT_CHOICES }
        ?: RZ_ASPECT_ORIGINAL

internal fun nextRzAspect(current: String): String =
    RZ_ASPECT_CYCLE[(RZ_ASPECT_CYCLE.indexOf(current) + 1) % RZ_ASPECT_CYCLE.size]

internal fun rzDirectAspectScale(ratio: String, source: Double, width: Int, height: Int): Pair<Float, Float> {
    // The native direct decoder already controls the original display geometry.
    // Do not transform it at startup in Original mode.
    if (ratio == RZ_ASPECT_ORIGINAL || ratio == "fill" || width <= 0 || height <= 0 ||
        !source.isFinite() || source !in 0.1..10.0)
        return 1f to 1f
    val target = when (ratio) {
        "16:9" -> 16.0 / 9
        "16:10" -> 16.0 / 10
        "4:3" -> 4.0 / 3
        "2.35" -> 2.35
        else -> source
    }
    val fit = target / (width.toDouble() / height)
    val zoom = ratio == "panscan"
    return (if (zoom) maxOf(1.0, fit) else minOf(1.0, fit)).toFloat() to
        (if (zoom) maxOf(1.0, 1.0 / fit) else minOf(1.0, 1.0 / fit)).toFloat()
}
