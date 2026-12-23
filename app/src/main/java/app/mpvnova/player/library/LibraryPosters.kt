package app.mpvnova.player.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.Future

internal object LibraryPosters {
    private val worker=Executors.newFixedThreadPool(4){r->Thread(r,"rz-posters").apply{isDaemon=true}}
    private val main=Handler(Looper.getMainLooper())
    private val diskLock=Any()
    private val memory=object:LruCache<String,Bitmap>(4*1024*1024){override fun sizeOf(key:String,value:Bitmap)=value.byteCount}
    private fun dir(ctx:Context)=File(ctx.cacheDir,"rz-library-posters")
    fun limit(ctx:Context)=LibraryDb.prefs(ctx).getInt("poster_cache_mb",20).coerceIn(0,200)
    fun bytes(ctx:Context):Long=synchronized(diskLock){ dir(ctx).listFiles()?.filter{it.isFile}?.sumOf{it.length()}?:0L }
    fun clear(ctx:Context){synchronized(diskLock){dir(ctx).listFiles()?.forEach{it.delete()}};memory.evictAll()}
    fun trim(ctx:Context){synchronized(diskLock){trimLocked(dir(ctx),limit(ctx)*1024L*1024)}}
    private fun trimLocked(dir:File,max:Long){
        val files=dir.listFiles()?.filter{it.isFile&&it.name.endsWith(".jpg")}?.sortedBy{it.lastModified()}?:return
        var total=files.sumOf{it.length()}
        for(f in files){if(total<=max)break;val n=f.length();if(f.delete())total-=n}
    }
    fun load(context:Context,path:String?,image:ImageView):Future<*>?{
        image.tag=path
        image.setImageDrawable(null)
        if(path==null||!path.matches(Regex("/[a-zA-Z0-9._-]{1,160}")))return null
        memory.get(path)?.let{image.setImageBitmap(it);return null}
        val ctx=context.applicationContext
        return worker.submit{
            val bitmap=runCatching{read(ctx,path)}.getOrNull()?:return@submit
            memory.put(path,bitmap)
            if(!Thread.currentThread().isInterrupted) main.post{if(image.tag==path)image.setImageBitmap(bitmap)}
        }
    }
    private fun read(ctx:Context,path:String):Bitmap?{
        val hash=MessageDigest.getInstance("SHA-256").digest(path.toByteArray()).joinToString(""){ "%02x".format(it.toInt()and 255) }
        val dir=dir(ctx);val file=File(dir,"$hash.jpg")
        if(limit(ctx)>0) synchronized(diskLock){
            if(file.isFile){val bitmap=BitmapFactory.decodeFile(file.path);if(bitmap!=null){file.setLastModified(System.currentTimeMillis());return bitmap};file.delete()}
        }
        val conn=URL("https://image.tmdb.org/t/p/w342$path").openConnection() as HttpURLConnection
        conn.connectTimeout=6000;conn.readTimeout=8000;conn.instanceFollowRedirects=false
        val data=try{
            if(conn.responseCode!=200)return null
            conn.inputStream.use{input->
                val out=ByteArrayOutputStream();val buffer=ByteArray(8192)
                while(true){if(Thread.currentThread().isInterrupted)return null;val n=input.read(buffer);if(n<0)break;if(out.size()+n>1024*1024)return null;out.write(buffer,0,n)}
                out.toByteArray()
            }
        }finally{conn.disconnect()}
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(data,0,data.size,bounds)
        if(bounds.outWidth<=0||bounds.outHeight<=0||bounds.outWidth>1000||bounds.outHeight>1800)return null
        val bitmap=BitmapFactory.decodeByteArray(data,0,data.size)?:return null
        if(limit(ctx)>0)synchronized(diskLock){
            if(dir.isDirectory||dir.mkdirs()){
                val tmp=File.createTempFile("poster-",".tmp",dir)
                try{tmp.writeBytes(data);if(!file.exists())tmp.renameTo(file);file.setLastModified(System.currentTimeMillis());trimLocked(dir,limit(ctx)*1024L*1024)}finally{tmp.delete()}
            }
        }
        return bitmap
    }
}
