package app.mpvnova.player.library

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.UUID
import org.json.JSONObject

internal data class LibrarySource(val id: String, val name: String, val kind: String, val location: String,
    val root: String, val series: Boolean, val online: Boolean = false, val lastScan: Long = 0)
internal data class LibraryFile(val sourceId: String, val target: String, val relative: String, val name: String,
    val key: String, val season: Int?, val episode: Int?, val size: Long, val sourceName: String, val position: Long)
internal data class LibraryCard(val key: String, val title: String, val year: Int?, val series: Boolean,
    val poster: String?, val count: Int, val available: Boolean, val tmdbId: Int?,
    val collection:Boolean=false,val movieCount:Int=0,val seriesCount:Int=0,val original:String=title)
internal data class ScanFile(val target: String, val relative: String, val name: String, val size: Long)
internal data class LibraryMatch(val id: Int, val title: String, val year: Int?, val poster: String?,val collectionId:Int?=null,val collectionTitle:String?=null,val collectionPoster:String?=null)

internal class LibraryDb private constructor(context:Context) : SQLiteOpenHelper(context, "rz-library.db", null, 2) {
    companion object {
        @Volatile private var instance: LibraryDb? = null
        fun get(context: Context): LibraryDb = instance ?: synchronized(this) {
            instance ?: LibraryDb(context.applicationContext).also { instance = it }
        }
        private const val PREFS = "rz_library_ui"
        fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        fun enabled(context: Context) = prefs(context).getBoolean("enabled", false)
        fun source(name:String,kind:String,location:String,root:String,series:Boolean) =
            LibrarySource(UUID.randomUUID().toString(), name, kind, location, root, series)
    }
    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE sources(id TEXT PRIMARY KEY, name TEXT NOT NULL, kind TEXT NOT NULL, location TEXT NOT NULL, root TEXT NOT NULL, series INTEGER NOT NULL, online INTEGER NOT NULL DEFAULT 0, last_scan INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE titles(k TEXT PRIMARY KEY, title TEXT NOT NULL, year INTEGER, series INTEGER NOT NULL, poster TEXT, tmdb_id INTEGER, manual INTEGER NOT NULL DEFAULT 0, lookup_at INTEGER NOT NULL DEFAULT 0, lookup_lang TEXT NOT NULL DEFAULT '')")
        db.execSQL("CREATE TABLE files(source_id TEXT NOT NULL REFERENCES sources(id) ON DELETE CASCADE, target TEXT NOT NULL, relative TEXT NOT NULL, filename TEXT NOT NULL, k TEXT NOT NULL REFERENCES titles(k), season INTEGER, episode INTEGER, size INTEGER NOT NULL, added INTEGER NOT NULL, seen INTEGER NOT NULL, PRIMARY KEY(source_id,target))")
        db.execSQL("CREATE INDEX files_key ON files(k)")
        db.execSQL("CREATE INDEX files_source_seen ON files(source_id,seen)")
        db.execSQL("CREATE TABLE progress(target TEXT PRIMARY KEY, position INTEGER NOT NULL, duration INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX title_sort ON titles(series,title COLLATE NOCASE)")
        upgrade2(db)
    }
    override fun onUpgrade(db:SQLiteDatabase, oldVersion:Int,newVersion:Int) {if(oldVersion<2)upgrade2(db)}
    private fun upgrade2(db:SQLiteDatabase){
        db.execSQL("ALTER TABLE files ADD COLUMN folder_collection TEXT")
        db.execSQL("ALTER TABLE titles ADD COLUMN auto_collection TEXT")
        db.execSQL("ALTER TABLE titles ADD COLUMN original_title TEXT")
        db.execSQL("UPDATE titles SET original_title=title,lookup_at=0")
        db.execSQL("CREATE TABLE collections(k TEXT PRIMARY KEY,title TEXT NOT NULL,original_title TEXT NOT NULL,poster TEXT,tmdb_id INTEGER,manual INTEGER NOT NULL DEFAULT 0,custom INTEGER NOT NULL DEFAULT 0,hidden INTEGER NOT NULL DEFAULT 0,lookup_at INTEGER NOT NULL DEFAULT 0,lookup_lang TEXT NOT NULL DEFAULT '')")
        db.execSQL("CREATE TABLE manual_members(title_key TEXT PRIMARY KEY,collection_key TEXT NOT NULL)")
        db.execSQL("CREATE TABLE manual_edits(k TEXT PRIMARY KEY,title TEXT NOT NULL,poster TEXT,tmdb_id INTEGER)")
        db.execSQL("INSERT INTO manual_edits SELECT k,title,poster,tmdb_id FROM titles WHERE manual=1")
        db.execSQL("CREATE INDEX files_collection ON files(folder_collection,k)")
        db.execSQL("CREATE INDEX title_collection ON titles(auto_collection)")
        // Retain the prior index and progress until a complete re-scan rekeys series.
        db.execSQL("UPDATE sources SET last_scan=0")
        db.execSQL("""CREATE VIEW library_membership AS
            WITH folders AS (SELECT f.folder_collection AS ck FROM files f JOIN titles t ON t.k=f.k JOIN collections c ON c.k=f.folder_collection AND c.hidden=0 WHERE f.folder_collection IS NOT NULL GROUP BY f.folder_collection HAVING COUNT(DISTINCT f.k)>=2 AND MIN(t.series)=0),
            folder_members AS (SELECT f.k,MIN(f.folder_collection) AS ck FROM files f JOIN folders g ON g.ck=f.folder_collection GROUP BY f.k),
            tmdb_groups AS (SELECT t.auto_collection AS ck FROM titles t JOIN collections c ON c.k=t.auto_collection AND c.hidden=0 WHERE EXISTS(SELECT 1 FROM files f WHERE f.k=t.k) GROUP BY t.auto_collection HAVING COUNT(*)>=2)
            SELECT t.k,CASE WHEN m.title_key IS NOT NULL THEN (SELECT c.k FROM collections c WHERE c.k=m.collection_key AND c.hidden=0)
            ELSE COALESCE(fm.ck,g.ck) END AS ck
            FROM titles t LEFT JOIN manual_members m ON m.title_key=t.k
            LEFT JOIN folder_members fm ON fm.k=t.k LEFT JOIN tmdb_groups g ON g.ck=t.auto_collection""")
    }

    fun sources(): List<LibrarySource> = readableDatabase.rawQuery("SELECT * FROM sources ORDER BY name COLLATE NOCASE",null).use { c ->
        buildList { while(c.moveToNext()) add(LibrarySource(c.s(0), c.s(1), c.s(2), c.s(3), c.s(4), c.i(5)!=0,c.i(6)!=0,c.l(7))) }
    }
    fun addSource(source:LibrarySource) {
        writableDatabase.insertOrThrow("sources",null,ContentValues().apply {
            put("id",source.id);put("name",source.name);put("kind",source.kind);put("location",source.location);put("root",source.root);put("series",if(source.series)1 else 0)
        })
    }
    fun removeSource(id:String) {
        val db=writableDatabase
        db.beginTransaction();try {
            db.delete("sources","id=?",arrayOf(id))
            cleanup(db);db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    private fun cleanup(db:SQLiteDatabase) {
        db.execSQL("DELETE FROM titles WHERE manual=0 AND NOT EXISTS (SELECT 1 FROM files WHERE files.k=titles.k)")
    }
    fun hasFiles(id:String):Boolean=readableDatabase.rawQuery("SELECT 1 FROM files WHERE source_id=? LIMIT 1",arrayOf(id)).use{it.moveToFirst()}
    fun offline(id:String) { writableDatabase.execSQL("UPDATE sources SET online=0 WHERE id=?",arrayOf(id)) }
    // Upsert batches preserve first-seen date and manual matching. A failed traversal NEVER deletes missing files.
    fun insertBatch(source:LibrarySource, files:List<ScanFile>, generation:Long) {
        val db=writableDatabase
        db.beginTransaction();try {
            if (!db.rawQuery("SELECT 1 FROM sources WHERE id=? AND location=? AND root=? AND series=?",arrayOf(source.id,source.location,source.root,if(source.series)"1" else "0")).use {it.moveToFirst()}) return
            for(f in files) {
                val sourceFolder=(if(source.kind=="network")source.root else source.location).trimEnd('/').substringAfterLast('/').substringAfterLast(':').ifBlank{source.name}
                val n=LibraryNaming.parse(f.name,f.relative,source.series,sourceFolder)
                val ck=n.collection?.let{LibraryNaming.collectionKey(it)}
                if(ck!=null)ensureCollection(db,ck,n.collection!!)
                db.insertWithOnConflict("titles",null,ContentValues().apply {
                    put("k",n.key);put("title",n.title);put("original_title",n.title);put("year",n.year);put("series",if(source.series)1 else 0)
                },SQLiteDatabase.CONFLICT_IGNORE)
                db.execSQL("UPDATE titles SET original_title=? WHERE k=? AND (original_title IS NULL OR lookup_at=0)",arrayOf(n.title,n.key))
                applyEdit(db,n.key)
                val values=ContentValues().apply {
                    put("source_id",source.id);put("target",f.target);put("relative",f.relative);put("filename",f.name)
                    put("folder_collection",ck);put("k",n.key);put("season",n.season);put("episode",n.episode);put("size",f.size);put("added",generation);put("seen",generation)
                }
                if(db.insertWithOnConflict("files",null,values,SQLiteDatabase.CONFLICT_IGNORE)<0){
                    values.remove("added");db.update("files",values,"source_id=? AND target=?",arrayOf(source.id,f.target))
                }
            }
            db.setTransactionSuccessful()
        } finally {db.endTransaction()}
    }
    fun finishScan(source:LibrarySource,generation:Long) {
        val db=writableDatabase;db.beginTransaction();try{
            if(!db.rawQuery("SELECT 1 FROM sources WHERE id=? AND location=? AND root=? AND series=?",arrayOf(source.id,source.location,source.root,if(source.series)"1" else "0")).use{it.moveToFirst()})return
            db.delete("files","source_id=? AND seen<>?",arrayOf(source.id,generation.toString()))
            db.execSQL("UPDATE sources SET online=1,last_scan=? WHERE id=?",arrayOf<Any?>(generation,source.id))
            cleanup(db);db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }
    private data class CardQuery(val sql:String,val args:Array<String>)
    private fun cardQuery(series:Boolean,sourceId:String?,search:String,collectionKey:String?):CardQuery{
        val args=mutableListOf<String>()
        val sourceFilter=if(sourceId!=null) " WHERE f.source_id=?" else ""
        if(sourceId!=null)args.add(sourceId)
        val titleFilter=when{
            collectionKey!=null->{args.add(if(series)"1" else "0");args.add(collectionKey);"t.series=? AND m.ck=?"}
            else->{args.add(if(series)"1" else "0");"t.series=? AND m.ck IS NULL"}
        }
        // Filter source within member counts; collection cards stay only in the Films tab.
        val collectionRows=if(!series&&collectionKey==null) """
             UNION ALL SELECT c.k,c.title,NULL,0,c.poster,COUNT(DISTINCT b.identity),COALESCE(MAX(b.online),1),c.tmdb_id,1,
             COUNT(DISTINCT CASE WHEN b.series=0 THEN b.identity END),COUNT(DISTINCT CASE WHEN b.series=1 THEN b.identity END),c.original_title,COALESCE(MIN(b.added),0)
             FROM collections c LEFT JOIN library_membership m ON m.ck=c.k LEFT JOIN base b ON b.k=m.k
             WHERE c.hidden=0 GROUP BY c.k HAVING COUNT(b.k)>0 OR (c.custom=1 AND ${if(sourceId==null) "1" else "0"}=1)
        """ else ""
        val filter=if(search.isNotBlank()){
            val term="%"+search.replace("\\","\\\\").replace("%","\\%").replace("_","\\_")+"%"
            args.add(term);args.add(term)
            " WHERE title LIKE ? ESCAPE '\\' OR (collection=1 AND EXISTS(SELECT 1 FROM library_membership m JOIN titles t ON t.k=m.k JOIN base b ON b.k=t.k WHERE m.ck=result.k AND t.title LIKE ? ESCAPE '\\'))"
        }else ""
        val sql="""WITH base AS (SELECT f.k,t.series,
                CASE WHEN t.tmdb_id>0
                    THEN 'tmdb|' || t.series || '|' || t.tmdb_id
                    ELSE 'key|' || f.k END AS identity,
                COUNT(DISTINCT f.target) n,MAX(s.online) online,MIN(f.added) added
                FROM files f JOIN titles t ON t.k=f.k JOIN sources s ON s.id=f.source_id$sourceFilter GROUP BY f.k),
            result AS (SELECT t.k,t.title,t.year,t.series,t.poster,b.n,b.online,t.tmdb_id,0 AS collection,0 AS movies,0 AS shows,
                COALESCE(t.original_title,t.title) AS original,b.added
                FROM base b JOIN titles t ON t.k=b.k JOIN library_membership m ON m.k=t.k WHERE $titleFilter
                $collectionRows)
            , filtered AS (
                SELECT *, CASE
                    WHEN collection=0 AND tmdb_id>0
                    THEN 'tmdb|' || series || '|' || tmdb_id
                    ELSE 'key|' || k
                END AS identity
                FROM result$filter
            ), grouped AS (
                SELECT identity,MIN(k) AS representative,
                    SUM(n) AS total_n,
                    MAX(online) AS total_online,
                    MIN(added) AS first_added
                FROM filtered GROUP BY identity
            )
            SELECT f.k,f.title,f.year,f.series,f.poster,
                g.total_n AS n,g.total_online AS online,
                f.tmdb_id,f.collection,f.movies,f.shows,
                f.original,g.first_added AS added
            FROM grouped g JOIN filtered f
                ON f.identity=g.identity
                AND f.k=g.representative"""
        return CardQuery(sql,args.toTypedArray())
    }
    fun cards(series:Boolean,sourceId:String?,search:String,sort:String,offset:Int,collectionKey:String?=null):List<LibraryCard>{
        val q=cardQuery(series,sourceId,search,collectionKey)
        val order=when(sort){"za"->"title COLLATE NOCASE DESC";"new"->"g.first_added DESC";"old"->"g.first_added ASC";else->"title COLLATE NOCASE ASC"}
        return readableDatabase.rawQuery(q.sql+" ORDER BY $order,f.k LIMIT 20 OFFSET ?",q.args+offset.toString()).use{c->buildList{while(c.moveToNext())add(c.card())}}
    }
    fun count(series:Boolean,sourceId:String?,search:String,collectionKey:String?=null):Int{
        val q=cardQuery(series,sourceId,search,collectionKey)
        return readableDatabase.rawQuery("SELECT COUNT(*) FROM ("+q.sql+")",q.args).use{c->if(c.moveToFirst())c.i(0) else 0}
    }
    private fun ensureCollection(db:SQLiteDatabase,key:String,title:String,id:Int?=null,poster:String?=null,custom:Boolean=false){
        db.insertWithOnConflict("collections",null,ContentValues().apply{
            put("k",key);put("title",title);put("original_title",title);put("tmdb_id",id);put("poster",poster);put("custom",if(custom)1 else 0)
        },SQLiteDatabase.CONFLICT_IGNORE)
    }
    fun createCollection(name:String):String{
        val key="manual|"+UUID.randomUUID()
        val db=writableDatabase;ensureCollection(db,key,name,custom=true)
        // User-defined name remains fixed; its poster can still resolve automatically.
        return key
    }
    fun collectionChoices():List<Pair<String,String>> = readableDatabase.rawQuery(
        """SELECT c.k,c.title FROM collections c WHERE c.hidden=0 AND (c.custom=1 OR c.manual=1 OR EXISTS(SELECT 1 FROM library_membership m WHERE m.ck=c.k)) ORDER BY c.title COLLATE NOCASE""",null
    ).use{c->buildList{while(c.moveToNext())add(c.s(0) to c.s(1))}}
    fun setMembership(titleKey:String,collectionKey:String?){
        val db=writableDatabase
        if(collectionKey==null)db.delete("manual_members","title_key=?",arrayOf(titleKey))
        else db.insertWithOnConflict("manual_members",null,ContentValues().apply{put("title_key",titleKey);put("collection_key",collectionKey)},SQLiteDatabase.CONFLICT_REPLACE)
    }
    fun hideCollection(key:String){
        writableDatabase.execSQL("UPDATE collections SET hidden=1,manual=1 WHERE k=?",arrayOf(key))
    }
    fun posterChoices(collectionKey:String):List<Pair<String,String>> = readableDatabase.rawQuery(
        "SELECT DISTINCT t.title,t.poster FROM library_membership m JOIN titles t ON t.k=m.k WHERE m.ck=? AND t.poster IS NOT NULL ORDER BY t.title COLLATE NOCASE LIMIT 100",arrayOf(collectionKey)
    ).use{c->buildList{while(c.moveToNext())add(c.s(0) to c.s(1))}}
    fun setPoster(card:LibraryCard,path:String){
        match(card.key,LibraryMatch(card.tmdbId?:0,card.title,card.year,path),"manual",true,card.title,card.collection)
    }
    fun files(key:String,sourceId:String?=null):List<LibraryFile>{
        val args=if(sourceId==null) arrayOf(key) else arrayOf(key,sourceId)
        val clause=if(sourceId==null)"" else " AND f.source_id=?"
        return readableDatabase.rawQuery("""SELECT f.source_id,f.target,f.relative,f.filename,f.k,f.season,f.episode,f.size,s.name,COALESCE(p.position,0)
             FROM files f JOIN sources s ON s.id=f.source_id LEFT JOIN progress p ON p.target=f.target
             WHERE f.k IN (
                 SELECT b.k FROM titles a JOIN titles b
                 ON a.k=b.k OR (
                     a.tmdb_id>0 AND a.tmdb_id=b.tmdb_id
                     AND a.series=b.series
                 )
                 WHERE a.k=?
             )$clause ORDER BY COALESCE(f.season,0),COALESCE(f.episode,0),f.filename COLLATE NOCASE""",args).use{c->
            buildList{while(c.moveToNext())add(LibraryFile(c.s(0),c.s(1),c.s(2),c.s(3),c.s(4),c.ni(5),c.ni(6),c.l(7),c.s(8),c.l(9)))}
        }
    }
    fun pending(language:String,keys:List<String>):List<LibraryCard>{
        if(keys.isEmpty())return emptyList()
        val placeholders=keys.joinToString(","){"?"}
        val ago=System.currentTimeMillis()-7L*24*60*60*1000
        val args=(listOf(ago.toString(),language)+keys).toTypedArray()
        val db=readableDatabase
        val out=mutableListOf<LibraryCard>()
        db.rawQuery("""SELECT t.k,t.title,t.year,t.series,t.poster,0,1,t.tmdb_id,0,0,0,COALESCE(t.original_title,t.title) FROM titles t
            WHERE t.manual=0 AND (t.lookup_at=0 OR (t.tmdb_id IS NULL AND t.lookup_at<?) OR t.lookup_lang<>?) AND t.k IN ($placeholders) AND EXISTS(SELECT 1 FROM files f WHERE f.k=t.k)""",args).use{c->while(c.moveToNext())out.add(c.card())}
        db.rawQuery("""SELECT c.k,c.title,NULL,0,c.poster,0,1,c.tmdb_id,1,0,0,c.original_title FROM collections c
            WHERE c.manual=0 AND c.hidden=0 AND (c.lookup_at=0 OR (c.tmdb_id IS NULL AND c.lookup_at<?) OR c.lookup_lang<>?) AND c.k IN ($placeholders)""",args).use{c->while(c.moveToNext())out.add(c.card())}
        return out
    }
    fun match(key:String,match:LibraryMatch?,language:String,manual:Boolean=false,customName:String?=null,collection:Boolean=false) {
        val db=writableDatabase
        db.beginTransaction();try{
            val values=ContentValues().apply {
                put("lookup_at",System.currentTimeMillis());put("lookup_lang",language)
                if(match!=null){if(match.id>0)put("tmdb_id",match.id);put("poster",match.poster);put("title",customName?.takeIf{it.isNotBlank()}?:match.title)}
                else if(customName!=null)put("title",customName)
                if(manual)put("manual",1)
            }
            if(!collection&&match?.collectionId!=null&&match.collectionId>0){
                val ck="tmdb|"+match.collectionId
                ensureCollection(db,ck,match.collectionTitle?:"Collection",match.collectionId,match.collectionPoster)
                putAutoCollection(values,ck)
            }
            if(collection&&!manual&&db.rawQuery("SELECT custom FROM collections WHERE k=?",arrayOf(key)).use{it.moveToFirst()&&it.getInt(0)!=0})values.remove("title")
            db.update(if(collection)"collections" else "titles",values,if(manual)"k=?" else "k=? AND manual=0",arrayOf(key))
            if(manual&&!collection)db.execSQL("INSERT OR REPLACE INTO manual_edits(k,title,poster,tmdb_id) SELECT k,title,poster,tmdb_id FROM titles WHERE k=?",arrayOf(key))
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }
    private fun putAutoCollection(v:ContentValues,key:String){v.put("auto_collection",key)}
    private fun applyEdit(db:SQLiteDatabase,key:String){
        db.execSQL("""UPDATE titles SET title=(SELECT title FROM manual_edits WHERE k=?),poster=(SELECT poster FROM manual_edits WHERE k=?),tmdb_id=(SELECT tmdb_id FROM manual_edits WHERE k=?),manual=1
            WHERE k=? AND EXISTS(SELECT 1 FROM manual_edits WHERE k=?)""",arrayOf(key,key,key,key,key))
    }
    fun resetMatch(key:String,collection:Boolean=false){
        val db=writableDatabase
        if(!collection)db.delete("manual_edits","k=?",arrayOf(key))
        val table=if(collection)"collections" else "titles"
        db.execSQL("UPDATE $table SET title=COALESCE(original_title,title),poster=NULL,tmdb_id=NULL,manual=0,lookup_at=0,lookup_lang='' WHERE k=?",arrayOf(key))
    }
    fun saveProgress(target:String,position:Long,duration:Long) {
        val db=writableDatabase
        if(!db.rawQuery("SELECT 1 FROM files WHERE target=? LIMIT 1",arrayOf(target)).use{it.moveToFirst()})return
        if(position<5000L || (duration>0 && position>=duration-10000)) {db.delete("progress","target=?",arrayOf(target));return}
        db.insertWithOnConflict("progress",null,ContentValues().apply{put("target",target);put("position",position);put("duration",duration)},SQLiteDatabase.CONFLICT_REPLACE)
    }
    fun clearProgress(target:String) {writableDatabase.delete("progress","target=?",arrayOf(target))}
    data class RecentArt(val title:String,val poster:String?,val season:Int?,val episode:Int?,val position:Long?,val duration:Long?)
    fun recentArt(targets:List<String>):Map<String,RecentArt>{
        if(targets.isEmpty())return emptyMap()
        val keys=targets.distinct().take(100)
        return readableDatabase.rawQuery("""SELECT f.target,t.title,t.poster,f.season,f.episode,p.position,p.duration
            FROM files f JOIN titles t ON t.k=f.k LEFT JOIN progress p ON p.target=f.target WHERE f.target IN (${keys.joinToString(","){"?"}})""",keys.toTypedArray()).use{c->
            buildMap{while(c.moveToNext())put(c.s(0),RecentArt(c.s(1),c.getString(2),c.ni(3),c.ni(4),if(c.isNull(5))null else c.l(5),if(c.isNull(6))null else c.l(6)))}
        }
    }
    fun networkRecent():List<app.mpvnova.player.RecentHistoryItem> =
        readableDatabase.rawQuery("""SELECT f.target,t.title,s.name,f.filename,p.position,p.duration FROM progress p JOIN files f ON f.target=p.target
            JOIN titles t ON t.k=f.k JOIN sources s ON s.id=f.source_id WHERE s.kind='network' AND p.position>0 GROUP BY f.target ORDER BY p.rowid DESC LIMIT 50""",null).use{c->
            buildList{while(c.moveToNext())add(app.mpvnova.player.RecentHistoryItem(c.s(0),app.mpvnova.player.RecentOrigin.NETWORK,c.s(0),null,c.s(1),c.s(2),c.s(3).substringAfterLast('.',"").uppercase(),c.l(4),c.l(5),0,null))}
        }
    // Export only user-owned metadata and network progress, never the media index or image bytes.
    fun syncRecords():Map<String,String>{
        val db=readableDatabase
        val out=linkedMapOf<String,String>()
        db.rawQuery("SELECT k,title,poster,tmdb_id FROM manual_edits ORDER BY k",null).use{c->while(c.moveToNext()){
            out["edit:"+c.s(0)]=JSONObject().put("title",c.s(1)).put("poster",c.getString(2)?:JSONObject.NULL).put("tmdb",c.ni(3)?:JSONObject.NULL).toString()
        }}
        db.rawQuery("SELECT k,title,original_title,poster,tmdb_id,manual,custom,hidden FROM collections WHERE manual=1 OR custom=1 ORDER BY k",null).use{c->while(c.moveToNext()){
            out["collection:"+c.s(0)]=JSONObject().put("title",c.s(1)).put("original",c.s(2)).put("poster",if(c.i(5)!=0)c.getString(3)?:JSONObject.NULL else JSONObject.NULL)
                .put("tmdb",if(c.i(5)!=0)c.ni(4)?:JSONObject.NULL else JSONObject.NULL).put("manual",c.i(5)).put("custom",c.i(6)).put("hidden",c.i(7)).toString()
        }}
        db.rawQuery("SELECT title_key,collection_key FROM manual_members ORDER BY title_key",null).use{c->while(c.moveToNext())out["member:"+c.s(0)]=c.s(1)}
        db.rawQuery("SELECT target,position,duration FROM progress WHERE target LIKE 'mpvnova-net://%' ORDER BY target",null).use{c->while(c.moveToNext()){
            out["progress:"+c.s(0)]=JSONObject().put("position",c.l(1)).put("duration",c.l(2)).toString()
        }}
        return out
    }
    fun applySyncRecord(record:String,value:String?){
        val kind=record.substringBefore(':');val key=record.substringAfter(':')
        require(key.isNotBlank()&&key.length<=8192)
        val db=writableDatabase
        val o=if(value!=null&&kind!="member")JSONObject(value) else null
        db.beginTransaction();try{
            when(kind){
                "edit"->{
                    if(o==null)resetMatch(key)
                    else{
                        db.insertWithOnConflict("manual_edits",null,ContentValues().apply{
                            put("k",key);put("title",o.getString("title"));put("poster",o.nullString("poster"));put("tmdb_id",o.nullInt("tmdb"))
                        },SQLiteDatabase.CONFLICT_REPLACE)
                        applyEdit(db,key)
                    }
                }
                "collection"->{
                    if(o==null){
                        db.delete("collections","k=? AND custom=1",arrayOf(key))
                        db.execSQL("UPDATE collections SET title=original_title,poster=NULL,tmdb_id=NULL,manual=0,hidden=0,lookup_at=0,lookup_lang='' WHERE k=?",arrayOf(key))
                    }else{
                        db.insertWithOnConflict("collections",null,ContentValues().apply{
                            put("k",key);put("title",o.getString("title"));put("original_title",o.getString("original"))
                            put("poster",o.nullString("poster"));put("tmdb_id",o.nullInt("tmdb"));put("manual",o.getInt("manual"));put("custom",o.getInt("custom"));put("hidden",o.getInt("hidden"))
                        },SQLiteDatabase.CONFLICT_REPLACE)
                    }
                }
                "member"->setMembership(key,value)
                "progress"->{
                    require(key.startsWith("mpvnova-net://"))
                    if(o==null)db.delete("progress","target=?",arrayOf(key))
                    else{
                        val pos=o.getLong("position");val duration=o.getLong("duration")
                        require(pos>=0&&duration>=0)
                        db.insertWithOnConflict("progress",null,ContentValues().apply{put("target",key);put("position",pos);put("duration",duration)},SQLiteDatabase.CONFLICT_REPLACE)
                    }
                }
                else->throw IllegalArgumentException("Invalid sync record")
            }
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }
    fun upsertSyncedSource(source:LibrarySource){
        require(source.kind=="network")
        val db=writableDatabase
        val old=sources().firstOrNull{it.id==source.id}
        if(old==null){addSource(source);return}
        if(old.kind!="network")throw IllegalArgumentException("Source ID conflict")
        if(old.location!=source.location||old.root!=source.root||old.series!=source.series){
            db.beginTransaction();try{
                db.delete("files","source_id=?",arrayOf(source.id))
                db.execSQL("UPDATE sources SET name=?,location=?,root=?,series=?,online=0,last_scan=0 WHERE id=?",arrayOf<Any?>(source.name,source.location,source.root,if(source.series)1 else 0,source.id))
                cleanup(db);db.setTransactionSuccessful()
            }finally{db.endTransaction()}
        }else db.execSQL("UPDATE sources SET name=? WHERE id=?",arrayOf(source.name,source.id))
    }
    private fun JSONObject.nullString(key:String):String?=if(isNull(key))null else optString(key)
    private fun JSONObject.nullInt(key:String):Int?=if(isNull(key))null else optInt(key)
    private fun Cursor.s(i:Int)=getString(i)?:""
    private fun Cursor.i(i:Int)=getInt(i)
    private fun Cursor.l(i:Int)=getLong(i)
    private fun Cursor.ni(i:Int)=if(isNull(i))null else getInt(i)
    private fun Cursor.card()=LibraryCard(s(0),s(1),ni(2),i(3)!=0,getString(4),i(5),i(6)!=0,ni(7),i(8)!=0,i(9),i(10),s(11))
}
