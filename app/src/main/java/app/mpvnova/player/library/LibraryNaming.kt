package app.mpvnova.player.library

import java.text.Normalizer
import java.util.Locale

internal data class LibraryName(
    val title: String, val year: Int?, val season: Int?, val episode: Int?, val key: String,
)

internal object LibraryNaming {
    private val videoExtensions = setOf("mkv", "mp4", "m4v", "avi", "mov", "webm", "ts", "m2ts", "mpg", "mpeg", "wmv", "flv", "vob", "mxf", "3gp")
    private val episodePattern = Regex("""(?i)(?:^|[ ._\-\[(])s(\d{1,3})[ ._\-]*e(\d{1,4})(?=$|\D)|(?:^|[ ._\-\[(])(\d{1,3})x(\d{1,4})(?=$|\D)""")
    private val seasonFolder = Regex("""(?i)^(?:season|séria|serie|série|sezóna|s)\s*[._-]*\s*0*(\d{1,3})$""")
    private val episodeOnly = Regex("""(?i)^(?:e(?:p(?:isode|izóda)?)?\s*)?0*(\d{1,4})(?=$|[ ._\-])""")
    private val yearPattern = Regex("""(?<!\d)(19\d{2}|20\d{2})(?!\d)""")
    private val release = Regex("""(?i)(?:^|[ ._\-\[(])(?:2160p|1080[pi]|720p|480p|576p|4k|uhd|bluray|blu-ray|bdrip|brrip|webrip|web[- .]?dl|hdtv|remux|dvdrip|x26[45]|h[ .]?26[45]|hevc|avc|hdr10\+?|dolby[ .]?vision|dovi|aac|dts|truehd|atmos|ddp)(?=$|[ ._\-\])])""")
    private val sample = Regex("""(?i)(?:^|[ ._\-])(?:sample|trailer)(?:$|[ ._\-])""")
    fun video(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in videoExtensions && !sample.containsMatchIn(name.substringBeforeLast('.'))
    }
    fun normalized(text: String): String = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFKD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    private fun clean(text: String): String = text.replace(Regex("[._]+"), " ").replace(Regex("\\s+"), " ")
        .trim(' ', '-', '(', ')', '[', ']', '{', '}')
    fun parse(name: String, relativePath: String, series: Boolean): LibraryName {
        val raw = name.substringBeforeLast('.', name)
        val parents = relativePath.replace('\\', '/').split('/').dropLast(1).filter { it.isNotBlank() }
        val marker = episodePattern.find(raw)
        var season = marker?.groupValues?.let { (it[1].ifBlank { it[3] }).toIntOrNull() }
        var episode = marker?.groupValues?.let { (it[2].ifBlank { it[4] }).toIntOrNull() }
        val folderSeason = parents.lastOrNull()?.let { seasonFolder.matchEntire(it) }
        if (series && season == null && folderSeason != null) {
            season = folderSeason.groupValues[1].toIntOrNull()
            episode = episodeOnly.find(raw)?.groupValues?.get(1)?.toIntOrNull()
        }
        val base = if (series && marker != null) raw.substring(0, marker.range.first)
            else if (series && parents.isNotEmpty()) {
                if (folderSeason != null && parents.size >= 2) parents[parents.size - 2] else parents.last()
            } else raw
        val beforeRelease = release.find(base)?.let { base.substring(0, it.range.first) } ?: base
        // Preserve titles such as "1917" or "2001"; a year only counts after a title.
        val yearMatch = yearPattern.findAll(beforeRelease).lastOrNull { it.range.first > 0 && beforeRelease.substring(0,it.range.first).any(Char::isLetterOrDigit) }
        val year = yearMatch?.value?.toIntOrNull()
        val title = clean(yearMatch?.let { beforeRelease.substring(0, it.range.first) } ?: beforeRelease)
            .ifBlank { clean(raw).ifBlank { name } }
        val key = "${if(series) "tv" else "movie"}|${normalized(title)}|${year ?: ""}"
        return LibraryName(title, year, if (series) season else null, if (series) episode else null, key)
    }
}
