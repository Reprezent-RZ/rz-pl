package app.mpvnova.player.library

import java.text.Normalizer
import java.util.Locale

internal data class LibraryName(
    val title:String,val year:Int?,val season:Int?,val episode:Int?,val key:String,
    val collection:String?=null,
)
internal object LibraryNaming {
    private val videoExtensions=setOf("mkv","mp4","m4v","avi","mov","webm","ts","m2ts","mpg","mpeg","wmv","flv","vob","mxf","3gp")
    private val episodePattern=Regex("""(?i)(?:^|[ ._\-\[(])s(\d{1,3})[ ._\-]*e(\d{1,4})(?=$|\D)|(?:^|[ ._\-\[(])(\d{1,3})[x×](\d{1,4})(?=$|\D)""")
    private val seasonPattern=Regex("""(?i)^(?:season|séria|serie|série|sezóna|s)\s*[._-]*\s*0*(\d{1,3})$|^0*(\d{1,3})[. _-]*(?:season|séria|serie|série|sezóna)$""")
    private val episodeOnly=Regex("""(?i)^(?:e(?:p(?:isode|izóda|izoda)?)?\s*[._-]*)?0*(\d{1,4})(?=$|[ ._\-])""")
    private val yearPattern=Regex("""(?<!\d)(19\d{2}|20\d{2})(?!\d)""")
    private val release=Regex("""(?i)(?:^|[ ._\-\[(])(?:2160p|1080[pi]|720p|480p|576p|4k|uhd|bluray|blu-ray|bdrip|brrip|webrip|web[- .]?dl|hdtv|remux|dvdrip|x26[45]|h[ .]?26[45]|hevc|avc|hdr10\+?|dolby[ .]?vision|dovi|aac|dts|truehd|atmos|ddp)(?=$|[ ._\-\])])""")
    private val sample=Regex("""(?i)(?:^|[ ._\-])(?:sample|trailer)(?:$|[ ._\-])""")
    private val collectionSuffix=Regex("""(?i)(?:[\s._\-]*(?:\(|\[)?(?:collection|kolekcia|kolekce|saga|sága)(?:\)|\])?)$""")
    private val generic=setOf("filmy","film","movies","movie","serialy","serial","series","tv","tv shows","video","videos","media","knihovna","kniznica","collections","kolekcie","kolekce","kolekcia","4k","hd","uhd","1080p","2160p","anime","dokumenty","documentaries")
    fun video(name:String)=name.substringAfterLast('.',"").lowercase(Locale.ROOT) in videoExtensions&&!sample.containsMatchIn(name.substringBeforeLast('.'))
    fun normalized(text:String):String=Normalizer.normalize(text.lowercase(Locale.ROOT),Normalizer.Form.NFKD).replace(Regex("\\p{M}+"),"").replace(Regex("[^\\p{L}\\p{N}]+")," ").trim()
    private fun clean(text:String)=text.replace(Regex("[._]+")," ").replace(Regex("\\s+")," ").trim(' ','-','(',')','[',']','{','}')
    fun collectionLabel(text:String)=clean(text.replace(collectionSuffix,"")).ifBlank{clean(text)}
    private fun explicitCollection(text:String)=collectionSuffix.containsMatchIn(text)&&normalized(collectionLabel(text)) !in generic
    private fun seasonNumber(text:String):Int?=seasonPattern.matchEntire(text)?.groupValues?.let{it[1].ifBlank{it[2]}.toIntOrNull()}
    private fun category(text:String)=normalized(text) in generic || text.startsWith(".")
    fun collectionKey(title:String)="folder|"+normalized(title)
    fun parse(name:String,relativePath:String,series:Boolean,sourceFolder:String=""):LibraryName{
        val raw=name.substringBeforeLast('.',name)
        val parents=relativePath.replace('\\','/').split('/').dropLast(1).filter{it.isNotBlank()}
        val meaningful=parents.filterNot(::category)
        val explicit=meaningful.firstOrNull(::explicitCollection)
            ?:sourceFolder.takeIf(::explicitCollection)
        // Movie folders with multiple distinct titles become collections only in the database.
        // For series, do not treat ordinary show folders as film collections.
        val collection=explicit?.let(::collectionLabel)?:if(!series) meaningful.firstOrNull()?.let(::collectionLabel) else {
            val hierarchy=meaningful.takeWhile{seasonNumber(it)==null}
            if(hierarchy.size>=2)collectionLabel(hierarchy.first())
            else sourceFolder.takeIf{it.isNotBlank()&&!category(it)&&seasonNumber(it)==null}?.let(::collectionLabel)
        }
        val marker=episodePattern.find(raw)
        var season=marker?.groupValues?.let{it[1].ifBlank{it[3]}.toIntOrNull()}
        var episode=marker?.groupValues?.let{it[2].ifBlank{it[4]}.toIntOrNull()}
        val seasonIndex=meaningful.indexOfLast{seasonNumber(it)!=null}
        if(series){
            if(season==null&&seasonIndex>=0)season=seasonNumber(meaningful[seasonIndex])
            if(episode==null)episode=episodeOnly.find(raw)?.groupValues?.get(1)?.toIntOrNull()
            if(season==null&&episode!=null)season=1
        }
        // Folder is authoritative for shows. A season or episode-specific subfolder cannot
        // produce a separate series card. If selected root is itself a show, use its name.
        val showParents=(if(seasonIndex>=0)meaningful.take(seasonIndex) else meaningful)
            .filterNot{explicitCollection(it)||seasonNumber(it)!=null}
        val preferredFolder=when{
            showParents.size==1->showParents.single()
            seasonIndex>=0->showParents.lastOrNull()
            else->showParents.lastOrNull{!episodePattern.containsMatchIn(it)&&(!episodeOnly.containsMatchIn(it)||it==showParents.firstOrNull())}
        }
        val showFolder=preferredFolder
            ?:sourceFolder.takeIf{it.isNotBlank()&&!category(it)&&!explicitCollection(it)&&seasonNumber(it)==null}
        val markerTitle=marker?.let{clean(raw.substring(0,it.range.first))}?.takeIf{it.isNotBlank()}
        val base=if(series) showFolder?:markerTitle?:raw else raw
        val beforeRelease=release.find(base)?.let{base.substring(0,it.range.first)}?:base
        val yearMatch=yearPattern.findAll(beforeRelease).lastOrNull{it.range.first>0&&beforeRelease.substring(0,it.range.first).any(Char::isLetterOrDigit)}
        val year=yearMatch?.value?.toIntOrNull()
        val title=clean(yearMatch?.let{beforeRelease.substring(0,it.range.first)}?:beforeRelease).ifBlank{clean(raw).ifBlank{name}}
        return LibraryName(title,year,if(series)season else null,if(series)episode else null,
            "${if(series) "tv" else "movie"}|${normalized(title)}|${year?:""}",collection?.takeIf{normalized(it).isNotBlank()})
    }
}
