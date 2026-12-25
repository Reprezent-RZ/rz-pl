package app.mpvnova.player

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.mpvnova.player.library.*
import app.mpvnova.player.network.NetworkEntry
import app.mpvnova.player.network.NetworkProtocol
import app.mpvnova.player.network.NetworkModels
import app.mpvnova.player.network.NetworkRepository
import app.mpvnova.player.network.NetworkServer
import app.mpvnova.player.network.NetworkServerDialog
import app.mpvnova.player.network.NetworkServerStore
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors

/** Opt-in, read-only media library. Existing file browsing and playback are kept intact. */
internal class RzLibraryFragment : Fragment(), ShellFocusablePane {
    companion object {
        private val indexWorker=Executors.newSingleThreadExecutor{r->Thread(r,"rz-library-index").apply{isDaemon=true}}
        private val queryWorker=Executors.newSingleThreadExecutor{r->Thread(r,"rz-library-query").apply{isDaemon=true}}
        private val metadataWorker=Executors.newSingleThreadExecutor{r->Thread(r,"rz-library-metadata").apply{isDaemon=true}}
        private val manualWorker=Executors.newSingleThreadExecutor{r->Thread(r,"rz-library-manual").apply{isDaemon=true}}
        private const val REFRESH_MS=300000L
    }
    private val ui=Handler(Looper.getMainLooper())
    @Volatile private var active=false
    @Volatile private var epoch=0
    private var scanning=false
    private var repeatScan=false
    private var scanStatus=""
    private var lastUiReload=0L
    @Volatile private var visibleKeys=emptySet<String>()
    private var metadataRunning=false
    private var metadataRetryAfter=0L
    private var requestId=0
    private var tab=2
    private var page=0
    private var collectionKey:String?=null
    private var collectionTitle=""
    private var query=""
    private var sourceId:String?=null
    private var sort="az"
    private var listMode=false
    private var needsFocus=false
    private var sources=emptyList<LibrarySource>()
    private var root:LinearLayout?=null
    private lateinit var body:LinearLayout
    private lateinit var tabs:LinearLayout
    private var status:TextView?=null
    private var recycler:RecyclerView?=null
    private var adapter:LibraryGridAdapter?=null
    private var pages:TextView?=null
    private var previous:Button?=null
    private var next:Button?=null
    private var sourceButton:Button?=null

    private val periodic=object:Runnable{
        override fun run(){if(active){scan(false);ui.postDelayed(this,REFRESH_MS)}}
    }
    private val periodicSync=object:Runnable{
        override fun run(){if(active){refreshSync(false);ui.postDelayed(this,60000L)}}
    }
    private val treePicker=registerForActivityResult(ActivityResultContracts.OpenDocumentTree()){uri->
        if(uri!=null&&isAdded){
            try{
                requireContext().contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)
                val label=runCatching{DocumentsContract.getTreeDocumentId(uri).substringAfterLast('/').substringAfterLast(':')}.getOrDefault("")
                nameSource("tree",uri.toString(),"",label.ifBlank{tr("Priečinok","Složka","Folder")})
            }catch(_:Exception){toast(tr("Prístup k priečinku sa nepodarilo uložiť.","Přístup ke složce se nepodařilo uložit.","Could not retain folder access."))}
        }
    }

    private fun tr(sk:String,cs:String,en:String):String=when(context?.resources?.configuration?.let{androidx.core.os.ConfigurationCompat.getLocales(it).get(0)?.language}){"sk"->sk;"cs"->cs;else->en}
    private fun app():Context=requireContext().applicationContext
    private fun prefs()=LibraryDb.prefs(requireContext())
    private fun dp(n:Int)=requireContext().libDp(n)
    private fun toast(text:String){if(isAdded)Toast.makeText(requireContext(),text,Toast.LENGTH_SHORT).show()}
    private fun host()=activity as? MainActivity
    private fun notifyFocus(){host()?.notifyPaneFocused()}
    private fun text(value:String,size:Float=14f)=TextView(requireContext()).apply{
        this.text=value;textSize=size;setTextColor(0xffdedede.toInt());gravity=Gravity.CENTER_VERTICAL
    }
    private fun button(label:String, action:()->Unit)=Button(requireContext()).apply{
        text=label;isAllCaps=false;textSize=13f;minHeight=dp(42);minimumHeight=dp(42);setTextColor(Color.WHITE)
        background=libraryFocusBg(requireContext());setPadding(dp(9),dp(6),dp(9),dp(6))
        setOnClickListener{action()};setOnFocusChangeListener{_,focused->if(focused)notifyFocus()}
    }
    private fun LinearLayout.addButton(label:String,weight:Float=1f,action:()->Unit):Button{
        val b=button(label,action)
        addView(b,LinearLayout.LayoutParams(if(weight>0)0 else -2,-2,weight).apply{setMargins(dp(3),dp(3),dp(3),dp(3))})
        return b
    }
    private fun vertical()=LinearLayout(requireContext()).apply{orientation=LinearLayout.VERTICAL}
    private fun horizontal()=LinearLayout(requireContext()).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
    override fun onCreateView(inflater:LayoutInflater,container:ViewGroup?,state:Bundle?):View{
        val ctx=requireContext();val p=LibraryDb.prefs(ctx)
        sort=p.getString("sort","az")?:"az";listMode=p.getBoolean("list",false)
        sourceId=p.getString("filter_source",null)
        tab=if(!LibraryDb.enabled(ctx))2 else p.getInt("tab",0).coerceIn(0,2)
        return vertical().also{outer->
            outer.setPadding(dp(10),dp(8),dp(10),dp(6));root=outer
            tabs=horizontal();outer.addView(tabs,LinearLayout.LayoutParams(-1,-2))
            body=vertical();outer.addView(body,LinearLayout.LayoutParams(-1,0,1f))
            render()
        }
    }
    override fun onResume(){super.onResume();if(!isHidden)activate()}
    override fun onPause(){deactivate();super.onPause()}
    override fun onHiddenChanged(hidden:Boolean){super.onHiddenChanged(hidden);if(hidden)deactivate() else if(isResumed)activate()}
    override fun onDestroyView(){deactivate();requestId++;adapter=null;recycler=null;status=null;root=null;super.onDestroyView()}
    private fun activate(){
        if(root==null||active)return
        active=true;epoch++;reload()
        scan(false);refreshSync(true)
        ui.removeCallbacks(periodic);ui.postDelayed(periodic,REFRESH_MS)
        ui.removeCallbacks(periodicSync);ui.postDelayed(periodicSync,60000L)
    }
    private fun deactivate(){active=false;epoch++;visibleKeys=emptySet();ui.removeCallbacks(periodic);ui.removeCallbacks(periodicSync)}
    override fun focusFirstPaneTarget():Boolean{
        val r=root?:return false
        needsFocus=true
        val target=tabs.getChildAt(tab)?:r
        return target.requestFocus()
    }
    override fun onCompactModeChanged(compact:Boolean){if(root!=null){recycler?.layoutManager=GridLayoutManager(requireContext(),columns());reload()}}
    private fun columns()=if(listMode)1 else if(host()?.isCompactLayout()==true)3 else 5
    private fun switchTab(which:Int){
        if(which==2){collectionKey=null;collectionTitle=""}
        tab=which;page=0;query="";visibleKeys=emptySet();if(collectionKey==null)prefs().edit().putInt("tab",tab).apply()
        render();reload()
        if(host()?.isCompactLayout()!=true)tabs.getChildAt(tab)?.requestFocus()
    }
    private fun render(){
        if(root==null)return
        tabs.removeAllViews()
        listOf(tr("Filmy","Filmy","Movies"),tr("Seriály","Seriály","Series"),tr("Zdroje","Zdroje","Sources")).forEachIndexed{i,label->
            val b=tabs.addButton(label){switchTab(i)}
            if(tab==i)b.setTextColor(0xffff922f.toInt())
            if(i==0)b.setOnKeyListener{_,code,event->
                if(code==KeyEvent.KEYCODE_DPAD_LEFT&&event.action==KeyEvent.ACTION_DOWN&&host()?.isCompactLayout()!=true){host()?.returnFocusToRail();true} else  false
            }
        }
        body.removeAllViews();recycler=null;adapter=null;pages=null;previous=null;next=null;sourceButton=null
        status=text("",12f).apply{setTextColor(0xffaaaaaa.toInt());maxLines=2;setPadding(dp(4),dp(4),dp(4),dp(5))}
        if(collectionKey!=null&&tab!=2){
            val header=horizontal();body.addView(header)
            header.addButton("‹",0f){collectionKey=null;collectionTitle="";tab=0;page=0;query="";render();reload()}
            header.addView(text(collectionTitle,16f),LinearLayout.LayoutParams(0,-2,1f))
        }
        if(tab==2){
            body.addView(status,LinearLayout.LayoutParams(-1,-2))
            renderSourcesContent()
        } else {
            val row=horizontal();body.addView(row)
            sourceButton=row.addButton(sourceLabel()){chooseFilter()}
            row.addButton(sortLabel()){chooseSort()}
            row.addButton(if(listMode)tr("Zoznam","Seznam","List") else  tr("Plagáty","Plakáty","Posters")){listMode=!listMode;prefs().edit().putBoolean("list",listMode).apply();render();reload()}
            val row2=horizontal();body.addView(row2)
            row2.addButton(if(query.isBlank())tr("Hľadať","Hledat","Search") else  "⌕ $query"){searchDialog()}
            if(tab==0&&collectionKey==null)row2.addButton(tr("+ Kolekcia","+ Kolekce","+ Collection"),0f){createCollection(null)}
            else row2.addButton(tr("Obnoviť","Obnovit","Refresh"),0f){scan(true)}
            body.addView(status,LinearLayout.LayoutParams(-1,-2))
            val rv=RecyclerView(requireContext()).apply{
                layoutManager=GridLayoutManager(requireContext(),columns())
                itemAnimator=null;setHasFixedSize(false);clipToPadding=false
            }
            val a=LibraryGridAdapter(::openCard,::cardMenu,::notifyFocus).apply{listMode=this@RzLibraryFragment.listMode}
            rv.adapter=a;adapter=a;recycler=rv
            body.addView(rv,LinearLayout.LayoutParams(-1,0,1f))
            val footer=horizontal();body.addView(footer)
            previous=footer.addButton("‹"){if(page>0){page--;reload()}}
            pages=text("1 / 1").apply{gravity=Gravity.CENTER};footer.addView(pages,LinearLayout.LayoutParams(0,-2,1f))
            next=footer.addButton("›"){page++;reload()}
        }
        updateStatus()
    }
    private fun sourceLabel()=sources.firstOrNull{it.id==sourceId}?.name?:tr("Všetky zdroje","Všechny zdroje","All sources")
    private fun sortLabel()=when(sort){"za"->"Z – A";"new"->tr("Najnovšie","Nejnovější","Newest");"old"->tr("Najstaršie","Nejstarší","Oldest");else->"A – Z"}
    private fun updateStatus(){
        status?.text=when{
            scanStatus.isNotBlank()->scanStatus
            !LibraryDb.enabled(requireContext())->tr("Pridaj úložisko. RZ Player bude zatiaľ fungovať bez knižnice.","Přidej úložiště. RZ Player zatím funguje bez knihovny.","Add a source to enable the library.")
            else->""
        }
    }
    private fun renderSourcesContent(){
        if(root==null||tab!=2)return
        while(body.childCount>1)body.removeViewAt(1)
        val scroll=ScrollView(requireContext()).apply{isFillViewport=false}
        val content=vertical();scroll.addView(content);body.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val row=horizontal();content.addView(row)
        row.addButton(tr("Pridať NAS","Přidat NAS","Add NAS")){chooseNetworkServer()}
        row.addButton(tr("Pridať USB / lokálne","Přidat USB / místní","Add USB / local")){chooseLocal()}
        for(source in sources){
            val label=source.name+"  ·  "+(if(source.series)tr("Seriály","Seriály","Series") else  tr("Filmy","Filmy","Movies"))+
                "\n"+(if(source.online)tr("Dostupné","Dostupné","Available") else  tr("Nedostupné / čaká na kontrolu","Nedostupné / čeká na kontrolu","Unavailable / awaiting scan"))
            content.addView(button(label){sourceMenu(source)},LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(4)})
        }
        if(sources.isNotEmpty())content.addView(button(tr("Obnoviť knižnicu","Obnovit knihovnu","Refresh library")){scan(true)})
        content.addView(button(tr("TMDB · jazyk a API","TMDB · jazyk a API","TMDB · language and API")){tmdbSettings()})
        content.addView(button(tr("Obrázková cache","Obrázková cache","Poster cache")+" · "+LibraryPosters.limit(requireContext())+" MB"){cacheSettings()})
        val conf=LibrarySync.config(requireContext())
        content.addView(button(tr("Synchronizácia","Synchronizace","Synchronization")+" · "+if(conf==null)tr("Vypnutá","Vypnuto","Off") else if(LibrarySync.failed)tr("Nedostupná","Nedostupná","Unavailable") else tr("Zapnutá","Zapnuto","On")){syncSettings()})
        content.addView(text(tr("Médiá sú iba na čítanie. Zápis iba do zvoleného priečinka synchronizácie.","Média jsou pouze pro čtení. Zápis jen do zvolené synchronizační složky.","Media is read-only. Only the chosen sync folder is writable."),12f))
    }
    private fun reload(){
        val ctx=context?.applicationContext?:return
        if(root==null)return
        val req=++requestId;val selectedTab=tab;val selectedSource=sourceId;val selectedSort=sort;val needle=query;val requestedPage=page;val selectedCollection=collectionKey
        if(!LibraryDb.enabled(ctx)){
            sources=emptyList();adapter?.submitList(emptyList());pages?.text="1 / 1";previous?.isEnabled=false;next?.isEnabled=false
            if(tab==2)renderSourcesContent();updateStatus();return
        }
        queryWorker.execute{
            try{
                val db=LibraryDb.get(ctx);val ss=db.sources()
                val filtered=selectedSource?.takeIf{id->ss.any{it.id==id}}
                val count=if(selectedTab==2)0 else db.count(selectedTab==1,filtered,needle,selectedCollection)
                val last=((count-1).coerceAtLeast(0))/20
                val actual=requestedPage.coerceIn(0,last)
                val cards=if(selectedTab==2)emptyList() else  db.cards(selectedTab==1,filtered,needle,selectedSort,actual*20,selectedCollection)
                ui.post{
                    if(root==null||req!=requestId||tab!=selectedTab||collectionKey!=selectedCollection)return@post
                    sources=ss;sourceId=filtered;page=actual
                    if(tab==2){visibleKeys=emptySet();renderSourcesContent()}
                    else{
                        sourceButton?.text=sourceLabel();adapter?.submitList(cards)
                        pages?.text="${actual+1} / ${last+1} · $count"
                        previous?.isEnabled=actual>0;next?.isEnabled=actual<last
                        visibleKeys=cards.map{it.key}.toSet();scheduleMetadata(ctx)
                    }
                    updateStatus()
                }
            }catch(_:Exception){ui.post{if(root!=null&&req==requestId){scanStatus=tr("Knižnicu sa nepodarilo načítať.","Knihovnu se nepodařilo načíst.","Could not load library.");updateStatus()}}}
        }
    }
    private fun scan(force:Boolean){
        val ctx=context?.applicationContext?:return
        if(!active||!LibraryDb.enabled(ctx))return
        if(scanning){repeatScan=true;return}
        scanning=true;val tokenEpoch=epoch;val isActive={active&&epoch==tokenEpoch}
        scanStatus=tr("Kontrolujem úložiská…","Kontroluji úložiště…","Checking sources…");updateStatus()
        indexWorker.execute{
            try{
                val db=LibraryDb.get(ctx)
                for(source in db.sources()){
                    if(!isActive())break
                    if(!force&&source.online&&System.currentTimeMillis()-source.lastScan<REFRESH_MS)continue
                    try{LibraryScanner.scan(ctx,source,isActive){found,dirs->
                        ui.post{if(root!=null&&isActive()){scanStatus=source.name+" · "+tr("Nájdené","Nalezeno","Found")+" $found · "+tr("Priečinky","Složky","Folders")+" $dirs";updateStatus()}}
                        batchRefresh()
                    }}
                    catch(_:CancellationException){break}
                    catch(_:Exception){db.offline(source.id)}
                    batchRefresh()
                }
            }finally{
                ui.post{
                    scanning=false
                    if(root!=null){
                        scanStatus="";reload()
                        if(repeatScan&&active){repeatScan=false;scan(true)}
                    }
                }
            }
        }
    }
    // Resolve only the visible page, so a 10,000-title source never launches 10,000 TMDB requests.
    private fun scheduleMetadata(ctx:Context){
        if(!active||tab==2||visibleKeys.isEmpty()||metadataRunning||System.currentTimeMillis()<metadataRetryAfter)return
        val keys=visibleKeys.toList().take(20)
        val tokenEpoch=epoch
        metadataRunning=true
        metadataWorker.execute{
            var changed=false
            var failed=false
            try{
                val token=TmdbSettings.token(ctx)
                if(token.isNotBlank()){
                    val pref=LibraryDb.prefs(ctx)
                    val primary=pref.getString("tmdb_primary","sk")?:"sk"
                    val secondary=pref.getString("tmdb_secondary","cs")?:"cs"
                    val signature="$primary|$secondary"
                    val db=LibraryDb.get(ctx)
                    for(card in db.pending(signature,keys)){
                        if(!active||epoch!=tokenEpoch||card.key !in visibleKeys)break
                        val match=LibraryTmdb.automatic(card,token,primary,secondary)
                        if(!active||epoch!=tokenEpoch||card.key !in visibleKeys)break
                        db.match(card.key,match,signature,collection=card.collection)
                        changed=true
                        Thread.sleep(180)
                    }
                }
            }catch(_:Exception){failed=true}
            finally{ui.post{
                metadataRunning=false
                if(failed)metadataRetryAfter=System.currentTimeMillis()+60000L
                if(root!=null&&active&&(changed||keys.toSet()!=visibleKeys))reload()
            }}
        }
    }
    private fun batchRefresh(){
        ui.post{if(root!=null&&active&&System.currentTimeMillis()-lastUiReload>1200&&tab!=2){lastUiReload=System.currentTimeMillis();reload()}}
    }
    private fun chooseFilter(){
        val labels=listOf(tr("Všetky zdroje","Všechny zdroje","All sources"))+sources.map{it.name}
        AlertDialog.Builder(requireContext()).setTitle(tr("Zdroj","Zdroj","Source")).setItems(labels.toTypedArray()){_,i->
            sourceId=if(i==0)null else sources[i-1].id
            prefs().edit().putString("filter_source",sourceId).apply();page=0;reload()
        }.show()
    }
    private fun chooseSort(){
        val values=arrayOf("az","za","new","old")
        val labels=arrayOf("A – Z","Z – A",tr("Najnovšie pridané","Nejnovější přidané","Newest added"),tr("Najstaršie pridané","Nejstarší přidané","Oldest added"))
        AlertDialog.Builder(requireContext()).setTitle(tr("Zoradenie","Řazení","Sort")).setItems(labels){_,i->
            sort=values[i];prefs().edit().putString("sort",sort).apply();page=0;render();reload()
        }.show()
    }
    private fun input(label:String,initial:String="",password:Boolean=false,save:(String)->Unit){
        val e=EditText(requireContext()).apply{setText(initial);setSingleLine(true);if(password)inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD;selectAll()}
        val box=vertical().apply{setPadding(dp(20),dp(8),dp(20),0);addView(e)}
        AlertDialog.Builder(requireContext()).setTitle(label).setView(box)
            .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok){_,_->save(e.text.toString().trim())}.show()
    }
    private fun searchDialog(){input(tr("Hľadať podľa názvu","Hledat podle názvu","Search by title"),query){query=it;page=0;render();reload()}}
    private fun chooseLocal(){
        val labels=arrayOf(tr("Vybrať priečinok (USB / telefón)","Vybrat složku (USB / telefon)","Choose folder (USB / phone)"),tr("Prehliadať lokálny disk","Procházet místní disk","Browse local disk"))
        AlertDialog.Builder(requireContext()).setTitle(tr("Pridať úložisko","Přidat úložiště","Add storage")).setItems(labels){_,i->
            if(i==0)try{treePicker.launch(null)}catch(_:Exception){localVolumes()}
            else localVolumes()
        }.show()
    }
    private fun localVolumes(){
        val ctx=context?:return
        StorageVolumesHelper.loadStoragePlacesAsync(ctx){places->
            if(!isAdded||root==null)return@loadStoragePlacesAsync
            val labels=places.map{it.label}+tr("Zadať cestu","Zadat cestu","Enter path")
            AlertDialog.Builder(requireContext()).setTitle(tr("Lokálny disk","Místní disk","Local disk")).setItems(labels.toTypedArray()){_,i->
                if(i==places.size) input(tr("Cesta k priečinku","Cesta ke složce","Folder path"),"/storage/"){p->browseLocal(File(p))}
                else browseLocal(places[i].initialDir)
            }.show()
        }
    }
    private fun browseLocal(dir:File){
        val ctx=context?:return
        manualWorker.execute{
            val dirs=runCatching{dir.listFiles()?.filter{it.isDirectory&&!it.name.startsWith(".")}?.sortedBy{it.name.lowercase()}}.getOrNull()
            ui.post{
                if(!isAdded||root==null)return@post
                if(dirs==null){toast(tr("Priečinok nie je dostupný.","Složka není dostupná.","Folder unavailable."));return@post}
                val labels=listOf(tr("Použiť tento priečinok","Použít tuto složku","Use this folder"),"..")+dirs.map{it.name}
                AlertDialog.Builder(ctx).setTitle(dir.absolutePath).setItems(labels.toTypedArray()){_,i->
                    when(i){0->nameSource("path",dir.absolutePath,"",dir.name.ifBlank{"USB"});1->dir.parentFile?.let(::browseLocal);else->browseLocal(dirs[i-2])}
                }.show()
            }
        }
    }
    private fun chooseNetworkServer(){
        val ctx=context?:return
        NetworkServerStore.loadAllAsync(ctx){servers->
            if(!isAdded||root==null)return@loadAllAsync
            val labels=servers.map{it.displayTitle()+" · "+it.protocol.badgeLabel}+tr("Pridať server","Přidat server","Add server")
            AlertDialog.Builder(requireContext()).setTitle(tr("Sieťový zdroj","Síťový zdroj","Network source")).setItems(labels.toTypedArray()){_,i->
                if(i==servers.size)NetworkServerDialog.show(ctx,initial=null){created->NetworkServerStore.upsertAsync(ctx,created){browseNetwork(created,"")}}
                else browseNetwork(servers[i],"")
            }.show()
        }
    }
    private fun browseNetwork(server:NetworkServer,path:String){
        toast(tr("Načítavam priečinok…","Načítám složku…","Loading folder…"))
        NetworkRepository.listDirectoryAsync(server,path,{entries->
            if(!isAdded||root==null)return@listDirectoryAsync
            val dirs=entries.filter{it.isDirectory&&!it.name.startsWith(".")}.sortedBy{it.name.lowercase()}
            val labels=listOf(tr("Použiť tento priečinok","Použít tuto složku","Use this folder"),"..")+dirs.map{it.name}
            AlertDialog.Builder(requireContext()).setTitle(server.displayTitle()+" / "+path).setItems(labels.toTypedArray()){_,i->
                when(i){0->nameSource("network",server.id,path,path.substringAfterLast('/').ifBlank{server.displayTitle()});1->if(path.isNotBlank())browseNetwork(server,NetworkModels.parentRelativePath(path)) else  chooseNetworkServer();else->browseNetwork(server,dirs[i-2].path)}
            }.show()
        },{if(isAdded)toast(tr("Zdroj nie je dostupný.","Zdroj není dostupný.","Source unavailable."))})
    }
    private fun nameSource(kind:String,location:String,path:String,defaultName:String){
        val edit=EditText(requireContext()).apply{setText(defaultName);setSingleLine(true)}
        val types=RadioGroup(requireContext()).apply{orientation=RadioGroup.VERTICAL}
        val movies=RadioButton(requireContext()).apply{id=View.generateViewId();text=tr("Filmy","Filmy","Movies")}
        val series=RadioButton(requireContext()).apply{id=View.generateViewId();text=tr("Seriály","Seriály","Series")}
        types.addView(movies);types.addView(series);types.check(movies.id)
        val box=vertical().apply{setPadding(dp(20),dp(8),dp(20),0);addView(edit);addView(types)}
        AlertDialog.Builder(requireContext()).setTitle(tr("Nový zdroj","Nový zdroj","New source")).setView(box)
            .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok){_,_->
                val ctx=app();val source=LibraryDb.source(edit.text.toString().ifBlank{defaultName},kind,location,path,types.checkedRadioButtonId==series.id)
                queryWorker.execute{
                    runCatching{val db=LibraryDb.get(ctx);if(db.sources().none{it.kind==kind&&it.location==location&&it.root==path&&it.series==source.series})db.addSource(source);LibraryDb.prefs(ctx).edit().putBoolean("enabled",true).apply()}
                    LibrarySync.request(ctx,true);ui.post{if(root!=null){reload();scan(true)}}
                }
            }.show()
    }
    private fun sourceMenu(source:LibrarySource){
        AlertDialog.Builder(requireContext()).setTitle(source.name).setItems(arrayOf(tr("Obnoviť","Obnovit","Refresh"),tr("Odstrániť zdroj","Odstranit zdroj","Remove source"))){_,i->
            if(i==0)scan(true) else AlertDialog.Builder(requireContext()).setMessage(tr("Odstrániť zdroj iba z knižnice? Súbory zostanú nedotknuté.","Odstranit zdroj pouze z knihovny? Soubory zůstanou nedotčené.","Remove source from library only? Files will not be deleted."))
                .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok){_,_->
                    val ctx=app();queryWorker.execute{val db=LibraryDb.get(ctx);db.removeSource(source.id);LibraryDb.prefs(ctx).edit().putBoolean("enabled",db.sources().isNotEmpty()).apply();LibrarySync.request(ctx,true);ui.post{if(root!=null)reload()}}
                }.show()
        }.show()
    }
    private fun tmdbSettings(){
        val p=prefs();val primary=p.getString("tmdb_primary","sk")?:"sk";val secondary=p.getString("tmdb_secondary","cs")?:"cs"
        val labels=arrayOf(tr("API kľúč / token","API klíč / token","API key / token"),tr("Primárny jazyk","Primární jazyk","Primary language")+" · "+primary.uppercase(),tr("Sekundárny jazyk","Sekundární jazyk","Fallback language")+" · "+secondary.uppercase())
        AlertDialog.Builder(requireContext()).setTitle("TMDB").setItems(labels){_,i->
            if(i==0)input(tr("Vlož API kľúč alebo Read Access Token","Vlož API klíč nebo Read Access Token","Enter API key or Read Access Token"),password=true){value->
                val key=TmdbSettings.normalizeToken(value)
                if(!TmdbSettings.validToken(key)){toast(tr("Neplatný token","Neplatný token","Invalid token"));return@input}
                val ctx=app();manualWorker.execute{val ok=runCatching{TmdbSettings.saveToken(ctx,key);LibrarySync.request(ctx,true)}.isSuccess;ui.post{if(root!=null){toast(if(ok)tr("Uložené","Uloženo","Saved") else  tr("Uloženie zlyhalo","Uložení selhalo","Save failed"));if(ok){metadataRetryAfter=0;scan(true);reload()}}}}
            } else {
                val codes=arrayOf("sk","cs","en","de","pl","hu")
                val names=arrayOf("Slovenčina","Čeština","English","Deutsch","Polski","Magyar")
                AlertDialog.Builder(requireContext()).setTitle(labels[i]).setItems(names){_,n->p.edit().putString(if(i==1)"tmdb_primary" else "tmdb_secondary",codes[n]).apply();metadataRetryAfter=0;LibrarySync.request(app(),true);scan(true);reload()}.show()
            }
        }.show()
    }
    private fun cacheSettings(){
        val ctx=requireContext();val limits=intArrayOf(0,10,20,50,100,200);val items=limits.map{if(it==0)tr("Vypnutá","Vypnutá","Disabled") else  "$it MB"}+tr("Vymazať cache","Vymazat cache","Clear cache")
        AlertDialog.Builder(ctx).setTitle(tr("Cache plagátov","Cache plakátů","Poster cache")+" · "+String.format(java.util.Locale.ROOT,"%.1f MB",LibraryPosters.bytes(ctx)/1048576.0))
            .setItems(items.toTypedArray()){_,i->if(i==limits.size)LibraryPosters.clear(ctx) else {prefs().edit().putInt("poster_cache_mb",limits[i]).apply();LibraryPosters.trim(ctx)};renderSourcesContent()}.show()
    }
    private fun queryFiles(card:LibraryCard,action:(List<LibraryFile>)->Unit){
        val ctx=app();val filter=sourceId
        queryWorker.execute{val files=LibraryDb.get(ctx).files(card.key,filter);ui.post{if(root!=null)action(files)}}
    }
    private fun openCard(card:LibraryCard){
        if(card.collection){collectionKey=card.key;collectionTitle=card.title;tab=if(card.movieCount==0&&card.seriesCount>0)1 else 0;page=0;query="";render();reload();return}
        queryFiles(card){files->
        if(files.isEmpty())return@queryFiles
        if(card.series)chooseSeason(card,files) else  chooseVersion(card,files,null)
    }}
    private fun chooseSeason(card:LibraryCard,files:List<LibraryFile>){
        val grouped=files.groupBy{it.season?:0}.toSortedMap()
        val keys=grouped.keys.toList()
        if(keys.size==1){chooseEpisode(card,grouped.getValue(keys[0]));return}
        val labels=keys.map{if(it==0)tr("Ostatné epizódy","Ostatní epizody","Other episodes") else  tr("Séria","Série","Season")+" $it"}
        AlertDialog.Builder(requireContext()).setTitle(card.title).setItems(labels.toTypedArray()){_,i->chooseEpisode(card,grouped.getValue(keys[i]))}.show()
    }
    private fun chooseEpisode(card:LibraryCard,files:List<LibraryFile>){
        val groups=files.groupBy{it.episode?.let{ep->"ep:$ep"}?:it.relative}.values.toList()
        val labels=groups.map{group->
            val f=group.first()
            if(f.episode!=null) "S"+(f.season?:0).toString().padStart(2,'0')+"E"+f.episode.toString().padStart(2,'0')+" · "+f.name
            else f.name
        }
        AlertDialog.Builder(requireContext()).setTitle(card.title).setItems(labels.toTypedArray()){_,i->chooseVersion(card,groups[i],null)}.show()
    }
    private fun chooseVersion(card:LibraryCard,files:List<LibraryFile>,forceStart:Boolean?){
        if(files.isEmpty())return
        if(files.size==1){
            playChoice(card,files.first(),forceStart)
            return
        }

        val ctx=requireContext()
        fun dp(n:Int)=(n*resources.displayMetrics.density+0.5f).toInt()

        fun shape(color:Int,stroke:Int):android.graphics.drawable.GradientDrawable =
            android.graphics.drawable.GradientDrawable().apply{
                setColor(color)
                cornerRadius=dp(16).toFloat()
                setStroke(dp(1),stroke)
            }

        val scroll=android.widget.ScrollView(ctx)
        val panel=android.widget.LinearLayout(ctx).apply{
            orientation=android.widget.LinearLayout.VERTICAL
            setPadding(dp(16),dp(8),dp(16),dp(12))
        }
        scroll.addView(panel)

        val dialog=AlertDialog.Builder(ctx)
            .setTitle(card.title)
            .setView(scroll)
            .setNegativeButton(tr("Zrušiť","Zrušit","Cancel"),null)
            .create()

        val subtitle=android.widget.TextView(ctx).apply{
            text=tr("Dostupné verzie","Dostupné verze","Available versions")+" · "+files.size
            textSize=14f
            setTextColor(0xFFFFA34D.toInt())
            setPadding(0,0,0,dp(12))
        }
        panel.addView(subtitle)

        for(file in files){
            val name=file.name
            val lower=name.lowercase()
            val quality=when{
                Regex("2160p|4k|uhd").containsMatchIn(lower)->"4K UHD"
                lower.contains("1080p")->"1080p Full HD"
                lower.contains("720p")->"720p HD"
                lower.contains("480p")->"480p"
                else->tr("Video","Video","Video")
            }

            val codec=when{
                Regex("hevc|[xh][. ]?265").containsMatchIn(lower)->"HEVC"
                Regex("avc|[xh][. ]?264").containsMatchIn(lower)->"H.264"
                lower.contains("av1")->"AV1"
                lower.contains("xvid")->"XviD"
                else->""
            }

            val format=name.substringAfterLast('.',"").uppercase()
            val tags=listOf(codec,format).filter{it.isNotBlank()}
            val size=if(file.size>=1073741824L)
                String.format(java.util.Locale.US,"%.1f GB",file.size/1073741824.0)
                else String.format(java.util.Locale.US,"%.0f MB",file.size/1048576.0)

            val row=android.widget.LinearLayout(ctx).apply{
                orientation=android.widget.LinearLayout.VERTICAL
                setPadding(dp(16),dp(14),dp(16),dp(14))
                isFocusable=true
                isClickable=true
                background=shape(0xFF202124.toInt(),0xFF383A40.toInt())
            }

            fun line(value:String,size:Float,color:Int){
                row.addView(android.widget.TextView(ctx).apply{
                    text=value
                    textSize=size
                    setTextColor(color)
                    setPadding(0,dp(3),0,dp(3))
                })
            }

            line("▶  "+quality,19f,0xFFF5F5F5.toInt())
            if(tags.isNotEmpty())
                line(tags.joinToString("  ·  "),14f,0xFFFFA34D.toInt())
            line(size+"  ·  "+file.sourceName,14f,0xFFDDDDDD.toInt())
            line(name,12f,0xFFAAAAAA.toInt())
            val technicalInfo = android.widget.TextView(ctx).apply {
                text = tr(
                    "Čítam metadáta…",
                    "Načítám metadata…",
                    "Reading metadata…"
                )
                textSize = 13f
                setTextColor(0xFFB8C5D4.toInt())
                setPadding(0, dp(8), 0, dp(4))
            }
            row.addView(technicalInfo)

            RzMediaProbe.analyze(ctx, file) { raw ->
                if (!dialog.isShowing) return@analyze

                if (raw.isNullOrBlank()) {
                    technicalInfo.text = tr(
                        "Metadáta nedostupné",
                        "Metadata nedostupná",
                        "Metadata unavailable"
                    )
                    return@analyze
                }

                val details = mutableListOf<String>()

                for (entry in raw.lineSequence()) {
                    val fields = entry.substringAfter('=').split('|')

                    when {
                        entry.startsWith("VIDEO=") && fields.size >= 6 -> {
                            val hdr = fields[5].takeUnless {
                                it == "UNKNOWN"
                            }.orEmpty()

                            details.add(
                                "Video: " + listOf(
                                    fields[0].uppercase(),
                                    fields[1] + " × " + fields[2],
                                    fields[3] + " FPS",
                                    if ((fields[4].toIntOrNull() ?: 0) > 0) fields[4] + "-bit" else "",
                                    hdr
                                ).filter { it.isNotBlank() }
                                    .joinToString(" · ")
                            )
                        }

                        entry.startsWith("AUDIO=") && fields.size >= 4 -> {
                            details.add(
                                "Audio: " + fields[1].uppercase() +
                                " · " + fields[0].uppercase() +
                                " · " + fields[2] + " ch"
                            )
                        }

                        entry.startsWith("SUBTITLE=") && fields.size >= 2 -> {
                            details.add(
                                tr("Titulky", "Titulky", "Subtitles") +
                                ": " + fields[1].uppercase() +
                                " · " + fields[0].uppercase()
                            )
                        }

                        entry.startsWith("DURATION=") -> {
                            val seconds = fields[0].toLongOrNull() ?: 0L
                            if (seconds > 0) {
                                details.add(
                                    tr("Dĺžka", "Délka", "Duration") +
                                    ": " + (seconds / 60) + " min"
                                )
                            }
                        }

                        entry.startsWith("BITRATE=") -> {
                            val bitrate = fields[0].toLongOrNull() ?: 0L
                            if (bitrate > 0) {
                                details.add(
                                    String.format(
                                        java.util.Locale.US,
                                        "Bitrate: %.1f Mb/s",
                                        bitrate / 1000000.0
                                    )
                                )
                            }
                        }
                    }
                }

                technicalInfo.text = details.joinToString("\n")
            }


            if(file.position>0)
                line(tr("Rozpozerané","Rozkoukané","In progress"),13f,0xFFFFA34D.toInt())

            row.setOnFocusChangeListener{_,focused->
                row.background=if(focused)
                    shape(0xFF35271C.toInt(),0xFFFFA34D.toInt())
                else shape(0xFF202124.toInt(),0xFF383A40.toInt())
            }

            row.setOnClickListener{
                dialog.dismiss()
                playChoice(card,file,forceStart)
            }

            panel.addView(row,android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply{bottomMargin=dp(10)})
        }

        dialog.show()
    }

    private fun playChoice(card:LibraryCard,file:LibraryFile,forceStart:Boolean?){
        if(forceStart!=null){play(card,file,if(forceStart)0L else file.position);return}
        if(file.position<=0){play(card,file,0);return}
        val labels=arrayOf(tr("Pokračovať v sledovaní","Pokračovat ve sledování","Continue watching"),tr("Prehrať od začiatku","Přehrát od začátku","Play from beginning"),tr("Vymazať pokrok","Vymazat pokrok","Clear progress"))
        AlertDialog.Builder(requireContext()).setTitle(card.title).setItems(labels){_,i->when(i){0->play(card,file,file.position);1->play(card,file,0);2->clearProgress(listOf(file))}}.show()
    }
    private fun play(card:LibraryCard,file:LibraryFile,position:Long){
        val host=host()?:return
        val source=sources.firstOrNull{it.id==file.sourceId}
        if(source==null){toast(tr("Zdroj nie je dostupný","Zdroj není dostupný","Source unavailable"));return}
        val launch:(Intent)->Unit={intent->
            intent.putExtra("title",if(card.series)file.name else card.title)
            intent.putExtra(EXTRA_RECENT_LAUNCH_TARGET,file.target)
            if(position>0)intent.putExtra("startfrom",position) else  intent.putExtra("from_start",true)
            host.launchPlayerIntent(intent)
        }
        try{
            when(source.kind){
                "network"->{
                    val ref=NetworkModels.parseNetworkRef(file.target)?:throw IllegalArgumentException()
                    val server=NetworkServerStore.findById(host,ref.serverId)?:throw IllegalArgumentException()
                    val entry=NetworkEntry(file.name,ref.path,false,file.size)
                    // Resolve existing sidecar subtitle URLs using the same network browser path.
                    manualWorker.execute{
                        val sidecars=runCatching{NetworkRepository.findMatchingSidecarSubtitles(entry,NetworkRepository.listDirectoryBlocking(server,NetworkModels.parentRelativePath(ref.path)))}.getOrDefault(emptyList())
                        ui.post{if(root!=null&&active)runCatching{ShellPlaybackLauncher.launchNetworkFile(host,server,entry,sidecarSubtitles=sidecars,playFromStart=position<=0,launch=launch)}.onFailure{toast(tr("Prehrávanie sa nepodarilo spustiť","Přehrávání se nepodařilo spustit","Could not start playback"))}}
                    }
                }
                "tree"->{
                    val intent=Intent(Intent.ACTION_VIEW,Uri.parse(file.target)).setClass(host,MPVActivity::class.java).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    intent.putExtra(EXTRA_RECENT_ORIGIN,RecentOrigin.OPEN_FOLDER.wireValue)
                    intent.putExtra(EXTRA_RECENT_TREE_URI,source.location);intent.putExtra(EXTRA_RECENT_DISPLAY_TITLE,file.name);intent.putExtra(EXTRA_RECENT_SOURCE_LABEL,source.name);launch(intent)
                }
                else->{
                    if(!File(file.target).canRead())throw IllegalArgumentException()
                    val intent=Intent(host,MPVActivity::class.java).putExtra("filepath",file.target).putExtra(EXTRA_RECENT_ORIGIN,RecentOrigin.STORAGE.wireValue)
                    intent.putExtra(EXTRA_RECENT_DISPLAY_TITLE,file.name);intent.putExtra(EXTRA_RECENT_SOURCE_LABEL,source.name);launch(intent)
                }
            }
        }catch(_:Exception){toast(tr("Prehrávanie sa nepodarilo spustiť","Přehrávání se nepodařilo spustit","Could not start playback"))}
    }
    private fun clearProgress(files:List<LibraryFile>){
        val ctx=app();queryWorker.execute{val db=LibraryDb.get(ctx);for(file in files){db.clearProgress(file.target);RecentHistoryStore.loadAll(ctx,false).filter{it.launchTarget==file.target}.forEach{RecentHistoryStore.remove(ctx,it.id)}};LibrarySync.request(ctx,true);ui.post{if(root!=null){toast(tr("Pokrok vymazaný","Pokrok vymazán","Progress cleared"));reload()}}}
    }
    private fun cardMenu(card:LibraryCard){
        if(card.collection){collectionMenu(card);return}
        queryFiles(card){files->
        val options=mutableListOf<String>();val actions=mutableListOf<()->Unit>()
        if(files.any{it.position>0}){options+=tr("Pokračovať v sledovaní","Pokračovat ve sledování","Continue watching");actions+={chooseVersion(card,files.filter{it.position>0},false)}
            options+=tr("Vymazať pokrok","Vymazat pokrok","Clear progress");actions+={clearProgress(files)}}
        options+=tr("Prehrať od začiatku","Přehrát od začátku","Play from beginning");actions+={if(card.series)chooseSeason(card,files) else  chooseVersion(card,files,true)}
        options+=if(card.series)tr("Upraviť seriál","Upravit seriál","Edit series") else  tr("Upraviť film","Upravit film","Edit movie");actions+={editCard(card)}
        options+=tr("Zaradiť do kolekcie","Zařadit do kolekce","Move to collection");actions+={chooseMembership(card)}
        AlertDialog.Builder(requireContext()).setTitle(card.title).setItems(options.toTypedArray()){_,i->actions[i]()}.show()
    }}
    private fun editCard(card:LibraryCard){
        val labels=arrayOf(tr("Upraviť názov","Upravit název","Edit title"),tr("Vyhľadať na TMDB","Vyhledat na TMDB","Search TMDB"),tr("Zmeniť plagát","Změnit plakát","Change poster"),tr("Obnoviť automatické priradenie","Obnovit automatické přiřazení","Reset automatic match"))
        AlertDialog.Builder(requireContext()).setTitle(card.title).setItems(labels){_,i->
            if(i==0)input(tr("Názov","Název","Title"),card.title){name->if(name.isNotBlank())saveEdit(card,null,name)}
            else if(i==1)input(tr("Vyhľadať na TMDB","Vyhledat na TMDB","Search TMDB"),card.title){name->manualSearch(card,name)}
            else if(i==2)choosePoster(card)
            else{val ctx=app();queryWorker.execute{LibraryDb.get(ctx).resetMatch(card.key,card.collection);LibrarySync.request(ctx,true);ui.post{if(root!=null){reload();scan(true)}}}}
        }.show()
    }
    private fun manualSearch(card:LibraryCard,name:String){
        val ctx=app();val primary=prefs().getString("tmdb_primary","sk")?:"sk"
        manualWorker.execute{
            val result=runCatching{val token=TmdbSettings.token(ctx);if(token.isBlank())null else LibraryTmdb.search(name,card.series,token,primary,collection=card.collection)}
            ui.post{
                if(root==null||!isAdded)return@post
                val items=result.getOrNull()
                if(items==null){toast(tr("Skontroluj TMDB API v zdrojoch","Zkontroluj TMDB API ve zdrojích","Check TMDB API in Sources"));return@post}
                if(items.isEmpty()){toast(tr("Nič sa nenašlo","Nic nebylo nalezeno","No matches"));return@post}
                val labels=items.map{it.match.title+(it.match.year?.let{y->" ($y)"}?:"")}
                AlertDialog.Builder(requireContext()).setTitle("TMDB").setItems(labels.toTypedArray()){_,i->
                    val match=items[i].match
                    val fallback=prefs().getString("tmdb_secondary","cs")?:"cs"
                    manualWorker.execute{
                        val resolved=runCatching{LibraryTmdb.details(match,card.series,card.collection,TmdbSettings.token(ctx),primary,fallback)}.getOrDefault(match)
                        ui.post{if(root!=null)saveEdit(card,resolved,null)}
                    }
                }.show()
            }
        }
    }
    private fun saveEdit(card:LibraryCard,match:LibraryMatch?,name:String?){
        val ctx=app()
        queryWorker.execute{LibraryDb.get(ctx).match(card.key,match,"manual",true,name,card.collection);LibrarySync.request(ctx,true);ui.post{if(root!=null)reload()}}
    }
    private fun createCollection(member:LibraryCard?){
        input(tr("Názov kolekcie","Název kolekce","Collection name")){name->
            if(name.isBlank())return@input
            val ctx=app();queryWorker.execute{
                val db=LibraryDb.get(ctx);val key=db.createCollection(name)
                member?.let{db.setMembership(it.key,key)}
                LibrarySync.request(ctx,true);ui.post{if(root!=null){tab=0;collectionKey=null;page=0;query="";render();reload()}}
            }
        }
    }
    private fun chooseMembership(card:LibraryCard){
        val ctx=app();queryWorker.execute{
            val choices=LibraryDb.get(ctx).collectionChoices()
            ui.post{
                if(root==null)return@post
                val labels=listOf(tr("Nová kolekcia","Nová kolekce","New collection"),tr("Bez kolekcie","Bez kolekce","No collection"),tr("Automatické zaradenie","Automatické zařazení","Automatic assignment"))+choices.map{it.second}
                AlertDialog.Builder(requireContext()).setTitle(card.title).setItems(labels.toTypedArray()){_,i->
                    if(i==0){createCollection(card);return@setItems}
                    queryWorker.execute{LibraryDb.get(ctx).setMembership(card.key,when(i){1->"";2->null;else->choices[i-3].first});LibrarySync.request(ctx,true);ui.post{if(root!=null)reload()}}
                }.show()
            }
        }
    }
    private fun collectionMenu(card:LibraryCard){
        val labels=arrayOf(tr("Otvoriť","Otevřít","Open"),tr("Upraviť názov alebo plagát","Upravit název nebo plakát","Edit title or poster"),tr("Použiť plagát člena","Použít plakát člena","Use member poster"),tr("Rozpustiť kolekciu","Rozpustit kolekci","Dissolve collection"))
        AlertDialog.Builder(requireContext()).setTitle(card.title).setItems(labels){_,i->
            when(i){
                0->openCard(card)
                1->editCard(card)
                2->{val ctx=app();queryWorker.execute{val posters=LibraryDb.get(ctx).posterChoices(card.key);ui.post{if(root!=null){if(posters.isEmpty())toast(tr("Plagáty zatiaľ nie sú dostupné","Plakáty zatím nejsou dostupné","No posters yet"))else posterDialog(card,posters)}}}}
                3->AlertDialog.Builder(requireContext()).setMessage(tr("Odstrániť iba kolekciu? Filmy aj seriály zostanú v knižnici.","Odstranit pouze kolekci? Filmy i seriály zůstanou v knihovně.","Remove only this collection? Movies and series stay in the library."))
                    .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok){_,_->val ctx=app();queryWorker.execute{LibraryDb.get(ctx).hideCollection(card.key);LibrarySync.request(ctx,true);ui.post{if(root!=null)reload()}}}.show()
            }
        }.show()
    }
    private fun choosePoster(card:LibraryCard){
        if(card.tmdbId==null||card.tmdbId<=0){manualSearch(card,card.title);return}
        val ctx=app();val primary=prefs().getString("tmdb_primary","sk")?:"sk";val fallback=prefs().getString("tmdb_secondary","cs")?:"cs"
        manualWorker.execute{
            val items=runCatching{LibraryTmdb.posters(card.tmdbId,card.series,card.collection,TmdbSettings.token(ctx),primary,fallback)}.getOrDefault(emptyList()).take(20)
            ui.post{if(root!=null){if(items.isEmpty())toast(tr("Plagáty sa nenašli","Plakáty nenalezeny","No posters found"))
                else posterDialog(card,items.map{(it.language?.uppercase()?:"—") to it.path})}}
        }
    }
    private fun posterDialog(card:LibraryCard,posters:List<Pair<String,String>>){
        val content=vertical();val scroll=ScrollView(requireContext());scroll.addView(content)
        val pending=mutableListOf<java.util.concurrent.Future<*>>()
        val dialog=AlertDialog.Builder(requireContext()).setTitle(card.title).setView(scroll).setNegativeButton(android.R.string.cancel,null).create()
        for((label,path) in posters.take(20)){
            val row=horizontal().apply{isFocusable=true;isClickable=true;background=libraryFocusBg(requireContext());setPadding(dp(6),dp(6),dp(6),dp(6))}
            val cover=ImageView(requireContext()).apply{scaleType=ImageView.ScaleType.CENTER_CROP}
            row.addView(cover,LinearLayout.LayoutParams(dp(54),dp(81)));row.addView(text(label,14f),LinearLayout.LayoutParams(0,-2,1f).apply{leftMargin=dp(12)})
            content.addView(row,LinearLayout.LayoutParams(-1,-2));LibraryPosters.load(requireContext(),path,cover)?.let{pending.add(it)}
            row.setOnClickListener{val ctx=app();queryWorker.execute{LibraryDb.get(ctx).setPoster(card,path);LibrarySync.request(ctx,true);ui.post{if(root!=null)reload()}};dialog.dismiss()}
        }
        dialog.setOnDismissListener{pending.forEach{it.cancel(true)}};dialog.show()
    }
    private fun refreshSync(force:Boolean){
        val ctx=context?.applicationContext?:return
        LibrarySync.request(ctx,force){result->
            if(root!=null&&active&&result==LibrarySync.Status.OK){
                sort=prefs().getString("sort","az")?:"az";listMode=prefs().getBoolean("list",false);adapter?.listMode=listMode
                recycler?.layoutManager=GridLayoutManager(requireContext(),columns());reload();if(!scanning)scan(false)
            }
        }
    }


    private var pendingQrServer:
        app.mpvnova.player.network.NetworkServer? = null
    private var pendingQrPath = ""

    private val syncQrLauncher = registerForActivityResult(
        com.journeyapps.barcodescanner.ScanContract()
    ){ result ->
        val server=pendingQrServer
        val path=pendingQrPath
        pendingQrServer=null
        pendingQrPath=""
        val raw=result.contents
        if(raw!=null && server!=null && root!=null){
            val code=app.mpvnova.player.library.LibrarySyncQr.decode(raw)
            if(code!=null)connectSync(server,path,code,false)
            else toast(tr("Neplatný QR kód","Neplatný QR kód","Invalid QR code"))
        }
    }

    private fun scanSyncQr(server:app.mpvnova.player.network.NetworkServer,path:String){
        pendingQrServer=server
        pendingQrPath=path
        val options=com.journeyapps.barcodescanner.ScanOptions()
        options.setDesiredBarcodeFormats(
            com.journeyapps.barcodescanner.ScanOptions.QR_CODE
        )
        options.setPrompt(tr("Naskenuj RZ Sync QR kód","Naskenuj RZ Sync QR kód","Scan RZ Sync QR code"))
        options.setBeepEnabled(false)
        options.setOrientationLocked(false)
        syncQrLauncher.launch(options)
    }

    private fun showSyncQr(code:String){
        val ctx=requireContext()
        val image=android.widget.ImageView(ctx)
        image.setImageBitmap(
            app.mpvnova.player.library.LibrarySyncQr.bitmap(code)
        )
        image.adjustViewBounds=true
        image.scaleType=android.widget.ImageView.ScaleType.FIT_CENTER
        val size=(240*resources.displayMetrics.density).toInt()
        image.maxWidth=size
        image.maxHeight=size
        val panel=android.widget.LinearLayout(ctx)
        panel.orientation=android.widget.LinearLayout.VERTICAL
        panel.gravity=android.view.Gravity.CENTER
        panel.addView(image,android.widget.LinearLayout.LayoutParams(size,size))
        val label=android.widget.TextView(ctx)
        label.text=code.chunked(5).joinToString("-")
        label.gravity=android.view.Gravity.CENTER
        label.setPadding(0,16,0,16)
        panel.addView(label)
        AlertDialog.Builder(ctx)
            .setTitle(tr("Párovanie RZ Sync","Párování RZ Sync","RZ Sync pairing"))
            .setView(panel)
            .setPositiveButton(android.R.string.ok,null)
            .show()
    }

    private val devicePairLauncher = registerForActivityResult(
        com.journeyapps.barcodescanner.ScanContract()
    ){ result ->
        val raw=result.contents
        if(raw!=null && root!=null){
            val ctx=requireContext().applicationContext
            AlertDialog.Builder(requireContext())
                .setTitle("RZ – párovanie zariadenia")
                .setMessage("Odoslať sieťové zdroje, prihlasovacie údaje a konfiguráciu synchronizácie do zariadenia, ktorého QR kód si naskenoval?")
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton("Odoslať"){_,_->
                    Thread{
                        val ok=runCatching{
                            val data=LibrarySync.exportPairing(ctx)
                            try{
                                app.mpvnova.player.library.LibraryDevicePairing.send(raw,data)
                            }finally{data.fill(0)}
                        }.isSuccess
                        ui.post{
                            if(root!=null)toast(
                                if(ok)"Konfigurácia odoslaná. Skontroluj druhé zariadenie."
                                else "Odoslanie zlyhalo"
                            )
                        }
                    }.start()
                }.show()
        }
    }

    private fun sendDevicePairing(){
        val options=com.journeyapps.barcodescanner.ScanOptions()
        options.setDesiredBarcodeFormats(
            com.journeyapps.barcodescanner.ScanOptions.QR_CODE
        )
        options.setPrompt("Naskenuj QR kód nového zariadenia")
        options.setBeepEnabled(false)
        options.setOrientationLocked(false)
        devicePairLauncher.launch(options)
    }

    private fun receiveDevicePairing(){
        val ctx=requireContext()
        val appCtx=ctx.applicationContext
        var dialog:AlertDialog?=null
        val receiver=runCatching{
            app.mpvnova.player.library.LibraryDevicePairing.Receiver{data->
                ui.post{
                    dialog?.dismiss()
                    if(data==null){
                        if(root!=null)toast("Platnosť párovania vypršala")
                    }else{
                        LibrarySync.importPairing(appCtx,data){status->
                            data.fill(0)
                            if(root!=null){
                                if(status==LibrarySync.Status.OK){
                                    toast("Zariadenie úspešne spárované")
                                    refreshSync(true)
                                    reload()
                                }else toast("Import konfigurácie zlyhal")
                            }
                        }
                    }
                }
            }
        }.getOrElse{
            toast("Lokálna sieť nie je dostupná")
            return
        }

        val image=android.widget.ImageView(ctx)
        image.setImageBitmap(
            app.mpvnova.player.library.LibrarySyncQr.bitmapRaw(receiver.qr)
        )
        val size=(260*resources.displayMetrics.density).toInt()
        val panel=android.widget.LinearLayout(ctx)
        panel.orientation=android.widget.LinearLayout.VERTICAL
        panel.gravity=android.view.Gravity.CENTER
        panel.addView(image,android.widget.LinearLayout.LayoutParams(size,size))
        val label=android.widget.TextView(ctx)
        label.text="Naskenuj tento QR kód v nastavenom RZ Playeri. Platnosť 2 minúty."
        label.gravity=android.view.Gravity.CENTER
        label.setPadding(16,16,16,16)
        panel.addView(label)

        dialog=AlertDialog.Builder(ctx)
            .setTitle(tr("Spárovať zariadenie","Spárovat zařízení","Pair device"))
            .setView(panel)
            .setNegativeButton(android.R.string.cancel,null)
            .create()

        dialog?.setOnDismissListener{receiver.close()}
        dialog?.show()
        receiver.start()
    }

    private fun syncSettings(){
        val ctx=requireContext()
        val conf=LibrarySync.config(ctx)

        if(conf==null){
            AlertDialog.Builder(ctx)
                .setTitle(tr("Synchronizácia a zariadenia","Synchronizace a zařízení","Sync and devices"))
                .setItems(arrayOf(
                    tr("Spárovať zariadenie","Spárovat zařízení","Pair device"),
                    tr("Vytvoriť novú synchronizáciu","Vytvořit novou synchronizaci","Create synchronization"),
                    tr("Manuálne párovanie","Ruční párování","Manual pairing")
                )){_,i->
                    when(i){
                        0->receiveDevicePairing()
                        1->chooseSyncServer(true)
                        2->chooseSyncServer(false)
                    }
                }.show()
        }else{
            AlertDialog.Builder(ctx)
                .setTitle(tr("Synchronizácia a zariadenia","Synchronizace a zařízení","Sync and devices"))
                .setItems(arrayOf(
                    tr("Synchronizovať teraz","Synchronizovat nyní","Sync now"),
                    tr("Pridať nové zariadenie","Přidat nové zařízení","Add new device"),
                    tr("Manuálne párovanie","Ruční párování","Manual pairing"),
                    tr("Odpojiť toto zariadenie","Odpojit toto zařízení","Disconnect this device")
                )){_,i->
                    when(i){
                        0->{
                            toast(tr("Synchronizujem…","Synchronizuji…","Syncing…"))
                            LibrarySync.request(ctx,true){r->
                                if(root!=null){
                                    toast(if(r==LibrarySync.Status.OK)
                                        tr("Synchronizované","Synchronizováno","Synced")
                                    else tr("Synchronizácia zlyhala","Synchronizace selhala","Sync failed"))
                                    refreshSync(false)
                                    reload()
                                }
                            }
                        }
                        1->sendDevicePairing()
                        2->showSyncQr(conf.code)
                        3->AlertDialog.Builder(ctx)
                            .setMessage(tr("Odpojiť iba toto zariadenie? Zdieľané dáta zostanú.","Odpojit pouze toto zařízení? Sdílená data zůstanou.","Disconnect this device only? Shared data remains."))
                            .setNegativeButton(android.R.string.cancel,null)
                            .setPositiveButton(android.R.string.ok){_,_->
                                LibrarySync.disconnect(ctx){
                                    if(root!=null)renderSourcesContent()
                                }
                            }.show()
                    }
                }.show()
        }
    }

    private fun legacySyncSettings(){
        val ctx=requireContext();val conf=LibrarySync.config(ctx)
        if(conf==null){
            AlertDialog.Builder(ctx).setTitle(tr("Synchronizácia cez SMB","Synchronizace přes SMB","SMB synchronization"))
                .setItems(arrayOf(tr("Vytvoriť synchronizáciu","Vytvořit synchronizaci","Create synchronization"),tr("Pripojiť ďalšie zariadenie","Připojit další zařízení","Join synchronization"))){_,i->chooseSyncServer(i==0)}.show()
        }else{
            val labels=arrayOf(tr("Synchronizovať teraz","Synchronizovat nyní","Sync now"),tr("Zobraziť párovací kód","Zobrazit párovací kód","Show pairing code"),tr("Vypnúť synchronizáciu","Vypnout synchronizaci","Disconnect"))
            AlertDialog.Builder(ctx).setTitle(tr("Synchronizácia","Synchronizace","Synchronization")).setItems(labels){_,i->
                when(i){
                    0->{toast(tr("Synchronizujem…","Synchronizuji…","Syncing…"));LibrarySync.request(ctx,true){r->if(root!=null){toast(if(r==LibrarySync.Status.OK)tr("Synchronizované","Synchronizováno","Synced")else tr("Synchronizácia zlyhala","Synchronizace selhala","Sync failed"));refreshSync(false);reload()}}}
                    1->showSyncQr(conf.code)
                    2->AlertDialog.Builder(ctx).setMessage(tr("Vypnúť iba na tomto zariadení? Zdieľané dáta zostanú.","Vypnout pouze na tomto zařízení? Sdílená data zůstanou.","Disconnect this device only? Shared data remains.")).setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok){_,_->LibrarySync.disconnect(ctx){if(root!=null)renderSourcesContent()}}.show()
                }
            }.show()
        }
    }
    private fun chooseSyncServer(create:Boolean){
        val ctx=requireContext()
        NetworkServerStore.loadAllAsync(ctx){all->
            if(root==null)return@loadAllAsync
            val servers=all.filter{it.protocol==NetworkProtocol.SMB}
            val labels=servers.map{it.displayTitle()}+tr("Pridať SMB server","Přidat SMB server","Add SMB server")
            AlertDialog.Builder(ctx).setTitle(tr("Vyber spoločné úložisko","Vyber společné úložiště","Select shared storage")).setItems(labels.toTypedArray()){_,i->
                if(i==servers.size)NetworkServerDialog.show(ctx,initial=null){server->if(server.protocol!=NetworkProtocol.SMB){toast("SMB");return@show};NetworkServerStore.upsertAsync(ctx,server){browseSync(server,"",create)}}
                else browseSync(servers[i],"",create)
            }.show()
        }
    }
    private fun browseSync(server:NetworkServer,path:String,create:Boolean){
        NetworkRepository.listDirectoryAsync(server,path,{entries->
            if(root==null)return@listDirectoryAsync
            val dirs=entries.filter{it.isDirectory&&!it.name.startsWith(".")&&!it.name.equals("RZ-Player-Sync",true)}.sortedBy{it.name.lowercase()}
            val canSelect=server.share.isNotBlank()||path.isNotBlank()
            val labels=listOf(tr("Použiť tento priečinok","Použít tuto složku","Use this folder"),"..")+dirs.map{it.name}
            AlertDialog.Builder(requireContext()).setTitle(server.displayTitle()+" / "+path).setItems(labels.toTypedArray()){_,i->
                when(i){
                    0->if(canSelect)confirmSync(server,path,create)else toast(tr("Vyber zdieľaný priečinok","Vyber sdílenou složku","Select a share"))
                    1->if(path.isBlank())chooseSyncServer(create)else browseSync(server,NetworkModels.parentRelativePath(path),create)
                    else->browseSync(server,dirs[i-2].path,create)
                }
            }.show()
        },{if(root!=null)toast(tr("Zdroj nie je dostupný","Zdroj není dostupný","Source unavailable"))})
    }
    private fun confirmSync(server:NetworkServer,path:String,create:Boolean){
        val ctx=requireContext()
        if(create){
            AlertDialog.Builder(ctx).setTitle(tr("Zapnúť synchronizáciu","Zapnout synchronizaci","Enable synchronization"))
                .setMessage(tr("V tomto priečinku vznikne RZ-Player-Sync. Nastavenia, heslá a pokrok budú šifrované. Filmy sa nemenia.","V této složce vznikne RZ-Player-Sync. Nastavení, hesla a pokrok budou šifrovány. Filmy se nemění.","RZ-Player-Sync will be created here. Settings, credentials and progress are encrypted. Media files are unchanged."))
                .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok){_,_->connectSync(server,path,LibrarySyncCodec.newCode(),true)}.show()
        }else{
            AlertDialog.Builder(ctx).setTitle(tr("Pripojiť zariadenie","Připojit zařízení","Join device"))
                .setMessage(tr("Sieťové zdroje, kolekcie, úpravy a nastavenia sa načítajú zo zdieľanej knižnice. Lokálne USB zdroje zostanú.","Síťové zdroje, kolekce, úpravy a nastavení se načtou ze sdílené knihovny. Místní USB zdroje zůstanou.","Network sources, collections, edits and settings will be loaded from the shared library. Local USB sources remain."))
                .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok){_,_->AlertDialog.Builder(ctx)
                    .setTitle(tr("Spôsob párovania","Způsob párování","Pairing method"))
                    .setItems(arrayOf(
                        tr("Naskenovať QR kód","Naskenovat QR kód","Scan QR code"),
                        tr("Zadať kód ručne","Zadat kód ručně","Enter code manually")
                    )){_,i->
                        if(i==0)scanSyncQr(server,path)
                        else input(tr("Párovací kód","Párovací kód","Pairing code")){code->if(LibrarySyncCodec.valid(code))connectSync(server,path,code,false)else toast(tr("Neplatný kód","Neplatný kód","Invalid code"))}
                    }.show()}.show()
        }
    }
    private fun connectSync(server:NetworkServer,path:String,code:String,create:Boolean){
        val ctx=app();toast(tr("Pripájam…","Připojuji…","Connecting…"))
        LibrarySync.connect(ctx,server,path,code,create){r->
            if(root==null)return@connect
            if(r==LibrarySync.Status.OK){
                if(create)showSyncQr(code)
                else toast(tr("Synchronizácia zapnutá","Synchronizace zapnuta","Synchronization enabled"))
                sort=prefs().getString("sort","az")?:"az";listMode=prefs().getBoolean("list",false);reload();scan(true)
            }else toast(tr("Pripojenie zlyhalo. Skontroluj kód, zdieľanie a právo zápisu.","Připojení selhalo. Zkontroluj kód, sdílení a právo zápisu.","Connection failed. Check the code, share and write permission."))
        }
    }

}
