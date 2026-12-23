package app.mpvnova.player.library

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.UUID

internal data class LibrarySource(val id: String, val name: String, val kind: String, val location: String,
    val root: String, val series: Boolean, val online: Boolean = false, val lastScan: Long = 0)
internal data class LibraryFile(val sourceId: String, val target: String, val relative: String, val name: String,
    val key: String, val season: Int?, val episode: Int?, val size: Long, val sourceName: String, val position: Long)
internal data class LibraryCard(val key: String, val title: String, val year: Int?, val series: Boolean,
    val poster: String?, val count: Int, val available: Boolean, val tmdbId: Int?)
internal data class ScanFile(val target: String, val relative: String, val name: String, val size: Long)
internal data class LibraryMatch(val id: Int, val title: String, val year: Int?, val poster: String?)

internal class LibraryDb private constructor(context:Context) : SQLiteOpenHelper(context, "rz-library.db", null, 1) {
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
    }
    override fun onUpgrade(db:SQLiteDatabase, oldVersion:Int,newVersion:Int) = Unit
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
        db.execSQL("DELETE FROM titles WHERE NOT EXISTS (SELECT 1 FROM files WHERE files.k=titles.k)")
        db.execSQL("DELETE FROM progress WHERE NOT EXISTS (SELECT 1 FROM files WHERE files.target=progress.target)")
    }
    fun offline(id:String) { writableDatabase.execSQL("UPDATE sources SET online=0 WHERE id=?",arrayOf(id)) }
    // Upsert batches preserve first-seen date and manual matching. A failed traversal NEVER deletes missing files.
    fun insertBatch(source:LibrarySource, files:List<ScanFile>, generation:Long) {
        val db=writableDatabase
        db.beginTransaction();try {
            if (!db.rawQuery("SELECT 1 FROM sources WHERE id=?",arrayOf(source.id)).use {it.moveToFirst()}) return
            for(f in files) {
                val n=LibraryNaming.parse(f.name,f.relative,source.series)
                db.insertWithOnConflict("titles",null,ContentValues().apply {
                    put("k",n.key);put("title",n.title);put("year",n.year);put("series",if(source.series)1 else 0)
                },SQLiteDatabase.CONFLICT_IGNORE)
                val values=ContentValues().apply {
                    put("source_id",source.id);put("target",f.target);put("relative",f.relative);put("filename",f.name)
                    put("k",n.key);put("season",n.season);put("episode",n.episode);put("size",f.size);put("added",generation);put("seen",generation)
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
            db.delete("files","source_id=? AND seen<>?",arrayOf(source.id,generation.toString()))
            db.execSQL("UPDATE sources SET online=1,last_scan=? WHERE id=?",arrayOf<Any?>(generation,source.id))
            cleanup(db);db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }
    fun cards(series:Boolean, sourceId:String?, search:String, sort:String, offset:Int):List<LibraryCard>{
        val args=mutableListOf(if(series)"1" else "0")
        val where=StringBuilder("t.series=?")
        if(sourceId!=null){where.append(" AND f.source_id=?");args.add(sourceId)}
        if(search.isNotBlank()){where.append(" AND t.title LIKE ? ESCAPE '\\'");args.add("%"+search.replace("\\","\\\\").replace("%","\\%").replace("_","\\_")+"%")}
        val order=when(sort){"za"->"t.title COLLATE NOCASE DESC";"new"->"MIN(f.added) DESC";"old"->"MIN(f.added) ASC";else->"t.title COLLATE NOCASE ASC"}
        args.add(offset.toString())
        return readableDatabase.rawQuery("""SELECT t.k,t.title,t.year,t.series,t.poster,COUNT(DISTINCT f.target),MAX(s.online),t.tmdb_id
             FROM titles t JOIN files f ON f.k=t.k JOIN sources s ON s.id=f.source_id
             WHERE $where GROUP BY t.k ORDER BY $order,t.k LIMIT 20 OFFSET ?""",args.toTypedArray()).use {c ->
            buildList{while(c.moveToNext())add(c.card())}
        }
    }
    fun count(series:Boolean, sourceId:String?,search:String):Int{
        val args=mutableListOf(if(series)"1" else "0")
        var where="t.series=?"
        if(sourceId!=null){where+=" AND f.source_id=?";args.add(sourceId)}
        if(search.isNotBlank()){where+=" AND t.title LIKE ? ESCAPE '\\'";args.add("%"+search.replace("\\","\\\\").replace("%","\\%").replace("_","\\_")+"%")}
        return readableDatabase.rawQuery("SELECT COUNT(DISTINCT t.k) FROM titles t JOIN files f ON f.k=t.k WHERE $where",args.toTypedArray()).use{c->if(c.moveToFirst())c.i(0) else  0}
    }
    fun files(key:String,sourceId:String?=null):List<LibraryFile>{
        val args=if(sourceId==null) arrayOf(key) else arrayOf(key,sourceId)
        val clause=if(sourceId==null)"" else " AND f.source_id=?"
        return readableDatabase.rawQuery("""SELECT f.source_id,f.target,f.relative,f.filename,f.k,f.season,f.episode,f.size,s.name,COALESCE(p.position,0)
             FROM files f JOIN sources s ON s.id=f.source_id LEFT JOIN progress p ON p.target=f.target
             WHERE f.k=?$clause ORDER BY COALESCE(f.season,0),COALESCE(f.episode,0),f.filename COLLATE NOCASE""",args).use{c->
            buildList{while(c.moveToNext())add(LibraryFile(c.s(0),c.s(1),c.s(2),c.s(3),c.s(4),c.ni(5),c.ni(6),c.l(7),c.s(8),c.l(9)))}
        }
    }
    fun pending(language:String,keys:List<String>):List<LibraryCard>{
        if(keys.isEmpty())return emptyList()
        val placeholders=keys.joinToString(","){"?"}
        // Retry failed matches only after a week, or immediately after language change.
        val ago=System.currentTimeMillis()-7L*24*60*60*1000
        return readableDatabase.rawQuery("""SELECT t.k,t.title,t.year,t.series,t.poster,0,1,t.tmdb_id FROM titles t
            WHERE t.manual=0 AND (t.lookup_at=0 OR (t.tmdb_id IS NULL AND t.lookup_at<?) OR t.lookup_lang<>?) AND t.k IN ($placeholders) AND EXISTS(SELECT 1 FROM files f WHERE f.k=t.k)
            ORDER BY t.lookup_at LIMIT 20""",(listOf(ago.toString(),language)+keys).toTypedArray()).use{c->buildList{while(c.moveToNext())add(c.card())}}
    }
    fun match(key:String,match:LibraryMatch?,language:String,manual:Boolean=false,customName:String?=null) {
        val values=ContentValues().apply {
            put("lookup_at",System.currentTimeMillis());put("lookup_lang",language)
            if(match!=null){put("tmdb_id",match.id);put("poster",match.poster);put("title",customName?.takeIf{it.isNotBlank()}?:match.title)}
            else if(customName!=null)put("title",customName)
            if(manual)put("manual",1)
        }
        writableDatabase.update("titles",values,if(manual)"k=?" else "k=? AND manual=0",arrayOf(key))
    }
    fun resetMatch(key:String) {
        val file=files(key).firstOrNull()?:return
        val series=key.startsWith("tv|")
        val parsed=LibraryNaming.parse(file.name,file.relative,series)
        writableDatabase.execSQL("UPDATE titles SET title=?,year=?,poster=NULL,tmdb_id=NULL,manual=0,lookup_at=0,lookup_lang='' WHERE k=?",arrayOf<Any?>(parsed.title,parsed.year,key))
    }
    fun saveProgress(target:String,position:Long,duration:Long) {
        val db=writableDatabase
        if(!db.rawQuery("SELECT 1 FROM files WHERE target=? LIMIT 1",arrayOf(target)).use{it.moveToFirst()})return
        if(position<5000L || (duration>0 && position>=duration-10000)) {db.delete("progress","target=?",arrayOf(target));return}
        db.insertWithOnConflict("progress",null,ContentValues().apply{put("target",target);put("position",position);put("duration",duration)},SQLiteDatabase.CONFLICT_REPLACE)
    }
    fun clearProgress(target:String) {writableDatabase.delete("progress","target=?",arrayOf(target))}
    private fun Cursor.s(i:Int)=getString(i)?:""
    private fun Cursor.i(i:Int)=getInt(i)
    private fun Cursor.l(i:Int)=getLong(i)
    private fun Cursor.ni(i:Int)=if(isNull(i))null else getInt(i)
    private fun Cursor.card()=LibraryCard(s(0),s(1),ni(2),i(3)!=0,getString(4),i(5),i(6)!=0,ni(7))
}
