package app.mpvnova.player.library

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import app.mpvnova.player.network.NetworkModels
import app.mpvnova.player.network.NetworkRepository
import app.mpvnova.player.network.NetworkServerStore
import java.io.File
import java.io.IOException
import java.util.ArrayDeque
import java.util.concurrent.CancellationException

internal object LibraryScanner {
    private const val BATCH = 100
    private const val MAX_DIRECTORIES = 50000
    private const val MAX_DEPTH = 64
    private data class Node(val path:String,val relative:String,val depth:Int)

    fun scan(context:Context,source:LibrarySource,active:()->Boolean,onBatch:(Int,Int)->Unit) {
        val db=LibraryDb.get(context)
        val generation=System.currentTimeMillis()
        val batch=ArrayList<ScanFile>(BATCH)
        val visited=HashSet<String>()
        val pending=ArrayDeque<Node>()
        val server=if(source.kind=="network")NetworkServerStore.findById(context,source.location)?:throw IOException("Saved server unavailable") else  null
        val tree=if(source.kind=="tree")Uri.parse(source.location) else  null
        val root=when(source.kind){
            "tree"->DocumentsContract.getTreeDocumentId(tree!!)
            "path"->File(source.location).canonicalPath
            else->source.root
        }
        pending.add(Node(root,"",0))
        var count=0
        fun checkActive(){if(!active()||Thread.currentThread().isInterrupted)throw CancellationException()}
        fun flush(){ if(batch.isNotEmpty()){checkActive();db.insertBatch(source,batch.toList(),generation);batch.clear();onBatch(count,visited.size)} }
        fun media(target:String,relative:String,name:String,size:Long){
            if(!LibraryNaming.video(name))return
            batch.add(ScanFile(target,relative,name,size));count++
            if(batch.size>=BATCH || count==20)flush()
        }
        fun addDirectory(path:String,relative:String,depth:Int){
            if(depth>MAX_DEPTH)throw IOException("Directory nesting limit")
            pending.add(Node(path,relative,depth))
        }
        while(pending.isNotEmpty()){
            checkActive()
            val entry=pending.removeFirst()
            if(!visited.add(entry.path))continue
            if(visited.size>MAX_DIRECTORIES)throw IOException("Directory limit")
            if(visited.size%10==0)onBatch(count,visited.size)
            when(source.kind){
                "network"->{
                    val s=server?:throw IOException("Server unavailable")
                    val children=NetworkRepository.listDirectoryBlocking(s,entry.path)
                    for(child in children){
                        checkActive()
                        if(child.name.equals("RZ-Player-Sync",true)||child.name.startsWith(".")||child.name==".."||child.name==".")continue
                        val relative=join(entry.relative,child.name)
                        if(child.isDirectory)addDirectory(child.path,relative,entry.depth+1)
                        else media(NetworkModels.encodeNetworkRef(s.id,child.path),relative,child.name,child.sizeBytes)
                    }
                }
                "tree"->{
                    val t=tree?:throw IOException("Tree unavailable")
                    val uri=DocumentsContract.buildChildDocumentsUriUsingTree(t,entry.path)
                    val projection=arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,DocumentsContract.Document.COLUMN_DISPLAY_NAME,DocumentsContract.Document.COLUMN_MIME_TYPE,DocumentsContract.Document.COLUMN_SIZE)
                    val cursor=context.contentResolver.query(uri,projection,null,null,null)?:throw IOException("Folder unavailable")
                    cursor.use{c->while(c.moveToNext()){
                        checkActive()
                        val id=c.getString(0)?:continue
                        val name=c.getString(1)?:continue
                        if(name.equals("RZ-Player-Sync",true)||name.startsWith("."))continue
                        val relative=join(entry.relative,name)
                        if(c.getString(2)==DocumentsContract.Document.MIME_TYPE_DIR)addDirectory(id,relative,entry.depth+1)
                        else media(DocumentsContract.buildDocumentUriUsingTree(t,id).toString(),relative,name,if(c.isNull(3))-1 else c.getLong(3))
                    }}
                }
                "path"->{
                    val dir=File(entry.path)
                    if(!dir.isDirectory||!dir.canRead())throw IOException("Folder unavailable")
                    val children=dir.listFiles()?:throw IOException("Folder unavailable")
                    for(child in children){
                        checkActive()
                        if(child.name.equals("RZ-Player-Sync",true)||child.name.startsWith("."))continue
                        val canonical=child.canonicalPath
                        // Do not follow symlinks or directories outside the selected root.
                        if(canonical!=child.absolutePath || !canonical.startsWith(root.trimEnd('/')+"/"))continue
                        val relative=join(entry.relative,child.name)
                        if(child.isDirectory)addDirectory(canonical,relative,entry.depth+1)
                        else if(child.isFile)media(canonical,relative,child.name,child.length())
                    }
                }
                else->throw IOException("Unknown source")
            }
        }
        flush();checkActive()
        // A disconnected removable filesystem can look like an empty mount directory.
        // Retain a previous index rather than deleting it on an unexpectedly empty scan.
        if(count==0&&(source.lastScan>0L||db.hasFiles(source.id))){db.offline(source.id);return}
        db.finishScan(source,generation);onBatch(count,visited.size)
    }
    private fun join(a:String,b:String)=if(a.isEmpty())b else "$a/$b"
}
