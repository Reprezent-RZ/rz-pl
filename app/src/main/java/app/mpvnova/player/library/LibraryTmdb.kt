package app.mpvnova.player.library

import app.mpvnova.player.requestTmdbJson
import java.net.URLEncoder
import org.json.JSONObject

internal object LibraryTmdb {
    private fun lang(value:String):String=when(value){"sk"->"sk-SK";"cs"->"cs-CZ";"de"->"de-DE";"pl"->"pl-PL";"hu"->"hu-HU";else->"en-US"}
    fun search(query:String,series:Boolean,token:String,language:String,year:Int?=null):List<Candidate>{
        if(query.isBlank()||token.isBlank())return emptyList()
        val type=if(series)"tv" else "movie"
        val filter=year?.let{ if(series)"&first_air_date_year=$it" else "&year=$it" }.orEmpty()
        val path="search/$type?query=${URLEncoder.encode(query,"UTF-8")}&include_adult=false&language=${lang(language)}$filter"
        val result=requestTmdbJson(path,token).optJSONArray("results")?:return emptyList()
        return buildList{
            for(i in 0 until minOf(result.length(),20)){
                val obj=result.optJSONObject(i)?:continue
                val id=obj.optInt("id",0);if(id<=0)continue
                val name=obj.clean(if(series)"name" else "title")?:continue
                val original=obj.clean(if(series)"original_name" else "original_title")?:name
                val date=obj.clean(if(series)"first_air_date" else "release_date")
                val poster=obj.clean("poster_path")?.takeIf{it.matches(Regex("/[a-zA-Z0-9._-]{1,160}"))}
                add(Candidate(LibraryMatch(id,name,date?.take(4)?.toIntOrNull(),poster),original))
            }
        }
    }
    data class Candidate(val match:LibraryMatch,val original:String)
    fun automatic(card:LibraryCard,token:String,primary:String,fallback:String):LibraryMatch?{
        val wanted=LibraryNaming.normalized(card.title)
        fun select(results:List<Candidate>):LibraryMatch?{
            val exact=results.filter{
                (LibraryNaming.normalized(it.match.title)==wanted||LibraryNaming.normalized(it.original)==wanted) &&
                    (card.year==null||it.match.year==card.year)
            }.distinctBy{it.match.id}
            return exact.singleOrNull()?.match
        }
        val first=select(search(card.title,card.series,token,primary,card.year))
        if(fallback==primary)return first
        if(first!=null&&first.poster!=null)return first
        val secondResults=search(card.title,card.series,token,fallback,card.year)
        if(first==null)return select(secondResults)
        val second=secondResults.firstOrNull{it.match.id==first.id}?.match
        return first.copy(poster=first.poster?:second?.poster)
    }
    private fun JSONObject.clean(key:String):String?=optString(key,"").trim().takeIf{it.isNotBlank()&&it!="null"}
}
