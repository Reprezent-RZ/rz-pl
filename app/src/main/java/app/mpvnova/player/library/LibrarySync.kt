package app.mpvnova.player.library

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import app.mpvnova.player.TmdbSettings
import app.mpvnova.player.network.NetworkModels
import app.mpvnova.player.network.NetworkProtocol
import app.mpvnova.player.network.NetworkServer
import app.mpvnova.player.network.NetworkServerStore
import app.mpvnova.player.network.SmbClientManager
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Explicit opt-in; shared SMB folder contains only authenticated encrypted small metadata. */
internal object LibrarySync {
    data class Config(val serverId:String,val parent:String,val code:String)
    enum class Status { OK, FAILED, DISABLED }
    private val worker=Executors.newSingleThreadExecutor{r->Thread(r,"rz-library-sync").apply{isDaemon=true}}
    private val main=Handler(Looper.getMainLooper())
    private val queued=AtomicBoolean(false)
    @Volatile private var lastAttempt=0L
    @Volatile var lastSuccess=0L
        private set
    @Volatile var failed=false
        private set
    private fun configFile(ctx:Context)=AtomicFile(File(ctx.noBackupFilesDir,"rz-sync-config"))
    private fun baseFile(ctx:Context)=AtomicFile(File(ctx.noBackupFilesDir,"rz-sync-base"))
    fun config(ctx:Context):Config?=runCatching{
        val j=JSONObject(configFile(ctx).openRead().bufferedReader().use{it.readText()})
        Config(j.getString("server"),j.getString("parent"),j.getString("code")).also{require(LibrarySyncCodec.valid(it.code))}
    }.getOrNull()
    private fun atomicWrite(file:AtomicFile,bytes:ByteArray){
        val out=file.startWrite()
        try{out.write(bytes);file.finishWrite(out)}catch(t:Throwable){file.failWrite(out);throw t}
    }
    private fun encode(map:Map<String,String>):ByteArray{
        val j=JSONObject();for((k,v)in map.toSortedMap())j.put(k,v)
        return JSONObject().put("version",2).put("records",j).toString().toByteArray(Charsets.UTF_8)
    }
    private fun decode(bytes:ByteArray):Map<String,String>{
        val j=JSONObject(String(bytes,Charsets.UTF_8));require(j.getInt("version")==2)
        val records=j.getJSONObject("records");require(records.length()<=100000)
        return buildMap{val it=records.keys();while(it.hasNext()){val k=it.next();require(k.length<=8192);put(k,records.getString(k))}}
    }
    private fun encrypt(conf:Config,map:Map<String,String>)=LibrarySyncCodec.encrypt(conf.code,encode(map))
    private fun decrypt(conf:Config,data:ByteArray)=decode(LibrarySyncCodec.decrypt(conf.code,data))
    private fun storeBase(ctx:Context,conf:Config,map:Map<String,String>)=atomicWrite(baseFile(ctx),encrypt(conf,map))
    private fun loadBase(ctx:Context,conf:Config)=decrypt(conf,baseFile(ctx).openRead().use{it.readBytes()})

    private fun serverJson(s:NetworkServer)=JSONObject().put("id",s.id).put("name",s.name).put("protocol",s.protocol.wireValue)
        .put("host",s.host).put("port",s.port?:JSONObject.NULL).put("share",s.share).put("path",s.basePath)
        .put("username",s.username).put("password",s.password).put("domain",s.domain).put("guest",s.guest).put("https",s.useHttps)
    private fun parseServer(j:JSONObject):NetworkServer{
        val protocol=NetworkProtocol.entries.firstOrNull{it.wireValue==j.getString("protocol")}?:throw IOException("Unsupported protocol")
        return NetworkServer(id=j.getString("id"),name=j.getString("name"),protocol=protocol,host=j.getString("host"),
            port=if(j.isNull("port"))null else j.getInt("port"),share=j.getString("share"),basePath=j.getString("path"),
            username=j.getString("username"),password=j.getString("password"),domain=j.getString("domain"),guest=j.getBoolean("guest"),useHttps=j.getBoolean("https"))
    }
    fun exportPairing(ctx:Context):ByteArray{
        val conf=config(ctx)?:throw IOException("Sync not configured")
        val server=NetworkServerStore.findById(ctx,conf.serverId)
            ?:throw IOException("Sync server unavailable")
        val servers=org.json.JSONArray()
        for(item in NetworkServerStore.loadAll(ctx)){
            servers.put(serverJson(item))
        }
        return JSONObject()
            .put("version",1)
            .put("server",serverJson(server))
            .put("servers",servers)
            .put("parent",conf.parent)
            .put("code",conf.code)
            .toString().toByteArray(Charsets.UTF_8)
    }

    fun importPairing(
        ctx:Context,
        data:ByteArray,
        callback:(Status)->Unit
    ){
        val app=ctx.applicationContext
        try{
            require(data.size<=1024*1024)
            val j=JSONObject(String(data,Charsets.UTF_8))
            require(j.getInt("version")==1)
            val server=parseServer(j.getJSONObject("server"))
            val code=j.getString("code")
            val parent=j.getString("parent")
            require(server.protocol==NetworkProtocol.SMB)
            require(LibrarySyncCodec.valid(code))
            val items=j.getJSONArray("servers")
            require(items.length()<=1000)
            val servers=(0 until items.length()).map{
                parseServer(items.getJSONObject(it))
            }
            connect(app,server,parent,code,false){status->
                if(status==Status.OK){
                    for(item in servers){
                        NetworkServerStore.upsert(app,item)
                    }
                    NetworkServerStore.upsert(app,server)
                }
                callback(status)
            }
        }catch(e:Exception){
            main.post{callback(Status.FAILED)}
        }
    }

    private fun snapshot(ctx:Context):Map<String,String>{
        val db=LibraryDb.get(ctx);val prefs=LibraryDb.prefs(ctx);val out=db.syncRecords().toMutableMap()
        for(source in db.sources().filter{it.kind=="network"}){
            val server=NetworkServerStore.findById(ctx,source.location)?:continue
            out["source:"+source.id]=JSONObject().put("name",source.name).put("root",source.root).put("series",source.series).put("server",serverJson(server)).toString()
        }
        out["setting:tmdb_token"]=TmdbSettings.token(ctx)
        out["setting:tmdb_primary"]=prefs.getString("tmdb_primary","sk")?:"sk"
        out["setting:tmdb_secondary"]=prefs.getString("tmdb_secondary","cs")?:"cs"
        out["setting:sort"]=prefs.getString("sort","az")?:"az"
        out["setting:list"]=prefs.getBoolean("list",false).toString()
        return out
    }
    private fun applyRecord(ctx:Context,key:String,value:String?){
        val db=LibraryDb.get(ctx);val p=LibraryDb.prefs(ctx)
        when(key.substringBefore(':')){
            "source"->{
                val id=key.substringAfter(':')
                if(value==null){if(db.sources().any{it.id==id&&it.kind=="network"})db.removeSource(id)}
                else{
                    val j=JSONObject(value);val server=parseServer(j.getJSONObject("server"))
                    require(server.id.isNotBlank()&&server.host.isNotBlank())
                    NetworkServerStore.upsert(ctx,server)
                    db.upsertSyncedSource(LibrarySource(id,j.getString("name"),"network",server.id,j.getString("root"),j.getBoolean("series")))
                }
                p.edit().putBoolean("enabled",db.sources().isNotEmpty()).apply()
            }
            "setting"->when(key.substringAfter(':')){
                "tmdb_token"->{val token=value.orEmpty();require(TmdbSettings.validToken(token));if(TmdbSettings.token(ctx)!=token)TmdbSettings.saveToken(ctx,token)}
                "tmdb_primary","tmdb_secondary"->{val name=key.substringAfter(':');val v=value?:if(name=="tmdb_primary")"sk" else "cs";require(v in listOf("sk","cs","en","de","pl","hu"));p.edit().putString(name,v).apply()}
                "sort"->{val v=value?:"az";require(v in listOf("az","za","new","old"));p.edit().putString("sort",v).apply()}
                "list"->p.edit().putBoolean("list",value=="true").apply()
                else->throw IOException("Unknown setting")
            }
            "progress"->{
                db.applySyncRecord(key,value)
                if(value==null)app.mpvnova.player.RecentHistoryStore.remove(ctx,key.substringAfter(':'))
            }
            "edit","collection","member"->db.applySyncRecord(key,value)
            else->throw IOException("Unknown sync record")
        }
    }
    private fun applyChanges(ctx:Context,local:Map<String,String>,remote:Map<String,String>,joining:Boolean){
        val current=snapshot(ctx)
        // Apply only unchanged records; edits made while an SMB request was in flight remain local
        // and will be included in the next round. Sources go first so imported positions can resolve.
        val keys=(local.keys+remote.keys).sortedWith(compareBy<String>{if(it.startsWith("source:"))0 else 1}.thenBy{it})
        for(key in keys)if(local[key]!=remote[key]&&(joining||local[key]==current[key]))applyRecord(ctx,key,remote[key])
    }
    fun connect(ctx:Context,server:NetworkServer,parent:String,code:String,create:Boolean,callback:(Status)->Unit){
        val app=ctx.applicationContext
        worker.execute{
            val result=runCatching{
                require(server.protocol==NetworkProtocol.SMB&&LibrarySyncCodec.valid(code))
                val conf=Config(server.id,NetworkModels.normalizeRelativePath(parent),LibrarySyncCodec.normalize(code))
                val local=snapshot(app)
                val remote=SmbClientManager.withLibrarySync(server,conf.parent,create){store->
                    val existing=store.read()
                    if(create){
                        if(existing!=null)throw IOException("A sync already exists")
                        store.write(encrypt(conf,local));local
                    }else decrypt(conf,existing?:throw IOException("No existing sync"))
                }
                if(!create)applyChanges(app,local,remote,true)
                storeBase(app,conf,remote)
                atomicWrite(configFile(app),JSONObject().put("server",conf.serverId).put("parent",conf.parent).put("code",conf.code).toString().toByteArray(Charsets.UTF_8))
                lastSuccess=System.currentTimeMillis();failed=false;Status.OK
            }.getOrElse{failed=true;Status.FAILED}
            main.post{callback(result)}
        }
    }
    fun disconnect(ctx:Context,callback:()->Unit){
        val app=ctx.applicationContext
        worker.execute{configFile(app).delete();baseFile(app).delete();lastSuccess=0;failed=false;main.post(callback)}
    }
    fun request(ctx:Context,force:Boolean=false,callback:((Status)->Unit)?=null){
        val app=ctx.applicationContext
        if(config(app)==null){callback?.let{main.post{it(Status.DISABLED)}};return}
        if(!force&&(System.currentTimeMillis()-lastAttempt<45000L||!queued.compareAndSet(false,true)))return
        worker.execute{
            lastAttempt=System.currentTimeMillis()
            val result=runCatching{
                val conf=config(app)?:return@runCatching Status.DISABLED
                val server=NetworkServerStore.findById(app,conf.serverId)?:throw IOException("Sync server unavailable")
                val base=loadBase(app,conf)
                val local=snapshot(app)
                val merged=SmbClientManager.withLibrarySync(server,conf.parent,false){store->
                    val remote=decrypt(conf,store.read()?:throw IOException("Sync file unavailable"))
                    val combined=LibrarySyncCodec.merge(base,local,remote)
                    if(combined!=remote)store.write(encrypt(conf,combined))
                    combined
                }
                applyChanges(app,local,merged,false)
                storeBase(app,conf,merged)
                lastSuccess=System.currentTimeMillis();failed=false;Status.OK
            }.getOrElse{failed=true;Status.FAILED}
            if(!force)queued.set(false)
            callback?.let{main.post{it(result)}}
        }
    }
}
