package app.mpvnova.player.library

import android.content.Context
import java.util.concurrent.Executors

internal object LibraryProgress {
    private val worker=Executors.newSingleThreadExecutor{r->Thread(r,"rz-library-progress").apply{isDaemon=true}}
    fun record(context:Context,target:String,position:Long,duration:Long,forceSync:Boolean=false){
        if(!LibraryDb.enabled(context))return
        val app=context.applicationContext
        worker.execute{runCatching{LibraryDb.get(app).saveProgress(target,position,duration);if(target.startsWith("mpvnova-net://"))LibrarySync.request(app,forceSync||position<=0)}}
    }
}
