package app.mpvnova.player.library

import app.mpvnova.player.requestTmdbJson
import java.net.URLEncoder
import org.json.JSONObject

internal object LibraryTmdb {
    private fun lang(value:String):String=when(value){"sk"->"sk-SK";"cs"->"cs-CZ";"de"->"de-DE";"pl"->"pl-PL";"hu"->"hu-HU";else->"en-US"}
    private fun type(series:Boolean,collection:Boolean)=if(collection)"collection" else if(series)"tv" else "movie"
    fun validPoster(path:String?)=path?.takeIf{it.matches(Regex("/[a-zA-Z0-9._-]{1,160}"))}
    fun languagePriority(primary:String,fallback:String)=listOf(primary,fallback,"en",null).distinct()
    data class Poster(val path:String,val language:String?,val rating:Double,val votes:Int)
    fun rankPosters(items:List<Poster>,primary:String,fallback:String):List<Poster>{
        val langs=languagePriority(primary,fallback)
        return items.filter{it.language in langs}.sortedWith(compareBy<Poster>{langs.indexOf(it.language)}.thenByDescending{it.votes>0}.thenByDescending{it.rating}.thenByDescending{it.votes}).distinctBy{it.path}
    }
    fun posters(id:Int,series:Boolean,collection:Boolean,token:String,primary:String,fallback:String):List<Poster>{
        if(id<=0)return emptyList()
        val languages=languagePriority(primary,fallback).joinToString(","){it?:"null"}
        val result=requestTmdbJson("${type(series,collection)}/$id/images?include_image_language=$languages",token).optJSONArray("posters")?:return emptyList()
        val items=buildList{
            for(i in 0 until minOf(result.length(),500)){
                val obj=result.optJSONObject(i)?:continue
                val path=validPoster(obj.clean("file_path"))?:continue
                add(Poster(path,obj.clean("iso_639_1"),obj.optDouble("vote_average",0.0),obj.optInt("vote_count",0)))
            }
        }
        return rankPosters(items,primary,fallback)
    }
    fun search(query:String,series:Boolean,token:String,language:String,year:Int?=null,collection:Boolean=false):List<Candidate>{
        if(query.isBlank()||token.isBlank())return emptyList()
        val filter=if(collection)"" else year?.let{if(series)"&first_air_date_year=$it" else "&year=$it"}.orEmpty()
        val path="search/${type(series,collection)}?query=${URLEncoder.encode(query,"UTF-8")}&include_adult=false&language=${lang(language)}$filter"
        val result=requestTmdbJson(path,token).optJSONArray("results")?:return emptyList()
        return buildList{
            for(i in 0 until minOf(result.length(),20)){
                val obj=result.optJSONObject(i)?:continue
                val id=obj.optInt("id",0);if(id<=0)continue
                val name=obj.clean(if(series||collection)"name" else "title")?:continue
                val original=obj.clean(if(series||collection)"original_name" else "original_title")?:name
                val date=obj.clean(if(series)"first_air_date" else "release_date")
                add(Candidate(LibraryMatch(id,name,date?.take(4)?.toIntOrNull(),validPoster(obj.clean("poster_path"))),original))
            }
        }
    }
    data class Candidate(val match:LibraryMatch,val original:String)
    fun details(match:LibraryMatch,series:Boolean,collection:Boolean,token:String,primary:String,fallback:String):LibraryMatch{
        val endpoint="${type(series,collection)}/${match.id}"
        val obj=requestTmdbJson("$endpoint?language=${lang(primary)}",token)
        val field=if(series||collection)"name" else "title"
        val primaryName=obj.clean(field)
        val originalName=obj.clean(if(series||collection)"original_name" else "original_title")
        // TMDB may return the original title when the requested translation is missing.
        val translated=if(fallback!=primary&&(primaryName==null||(originalName!=null&&primaryName==originalName))){
            requestTmdbJson("$endpoint?language=${lang(fallback)}",token).clean(field)?:primaryName
        }else primaryName
        val poster=posters(match.id,series,collection,token,primary,fallback).firstOrNull()?.path?:validPoster(obj.clean("poster_path"))?:match.poster
        val group=if(!series&&!collection)obj.optJSONObject("belongs_to_collection") else null
        return match.copy(title=translated?:match.title,poster=poster,
            collectionId=group?.optInt("id",0)?.takeIf{it>0},
            collectionTitle=group?.clean("name")?.let(LibraryNaming::collectionLabel),
            collectionPoster=validPoster(group?.clean("poster_path")))
    }
    fun automatic(card:LibraryCard,token:String,primary:String,fallback:String):LibraryMatch?{
        if(card.tmdbId!=null&&card.tmdbId>0)return details(LibraryMatch(card.tmdbId,card.title,card.year,card.poster),card.series,card.collection,token,primary,fallback)
        fun norm(value:String)=LibraryNaming.normalized(if(card.collection)LibraryNaming.collectionLabel(value) else value)
        val wanted=norm(card.original)
        fun select(results:List<Candidate>):LibraryMatch?=results.filter{
            (norm(it.match.title)==wanted||norm(it.original)==wanted)&&(card.year==null||it.match.year==card.year)
        }.distinctBy{it.match.id}.singleOrNull()?.match
        val query=if(card.collection)LibraryNaming.collectionLabel(card.original) else card.original
        val langs=languagePriority(primary,fallback).filterNotNull()
        for(language in langs){
            val match=select(search(query,card.series,token,language,card.year,card.collection))
            if(match!=null)return details(match,card.series,card.collection,token,primary,fallback)
        }
        return null
    }
    private fun JSONObject.clean(key:String):String?=optString(key,"").trim().takeIf{it.isNotBlank()&&it!="null"}
}
