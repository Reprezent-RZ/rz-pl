package app.mpvnova.player.library

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Future

private val ORANGE = 0xfff18427.toInt()
internal fun Context.libDp(value:Int)=(value*resources.displayMetrics.density+0.5f).toInt()
internal fun libraryBg(ctx:Context,focused:Boolean=false):GradientDrawable=GradientDrawable().apply{
    setColor(if(focused)0xff35291f.toInt() else 0xff202124.toInt())
    cornerRadius=ctx.libDp(10).toFloat()
    if(focused)setStroke(ctx.libDp(3),ORANGE)
}
internal fun libraryFocusBg(ctx:Context)=StateListDrawable().apply{
    addState(intArrayOf(android.R.attr.state_focused),libraryBg(ctx,true))
    addState(intArrayOf(android.R.attr.state_pressed),libraryBg(ctx,true))
    addState(intArrayOf(),libraryBg(ctx,false))
}
internal class LibraryGridAdapter(
    private val onPlay:(LibraryCard)->Unit, private val onMenu:(LibraryCard)->Unit,
    private val onFocus:()->Unit,
):ListAdapter<LibraryCard,LibraryGridAdapter.Holder>(object:DiffUtil.ItemCallback<LibraryCard>(){
    override fun areItemsTheSame(a:LibraryCard,b:LibraryCard)=a.key==b.key
    override fun areContentsTheSame(a:LibraryCard,b:LibraryCard)=a==b
}){
    var listMode=false
    override fun getItemViewType(position:Int)=if(listMode)1 else 0
    override fun onCreateViewHolder(parent:ViewGroup,viewType:Int):Holder{
        val ctx=parent.context;val list=viewType==1
        val root=LinearLayout(ctx).apply{
            orientation=if(list)LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity=if(list)Gravity.CENTER_VERTICAL else Gravity.TOP
            layoutParams=RecyclerView.LayoutParams(-1,-2).apply{setMargins(ctx.libDp(4),ctx.libDp(4),ctx.libDp(4),ctx.libDp(4))}
            setPadding(ctx.libDp(5),ctx.libDp(5),ctx.libDp(5),ctx.libDp(5))
            background=libraryFocusBg(ctx)
            isFocusable=true;isClickable=true;isLongClickable=true
        }
        val cover=if(list)FrameLayout(ctx).apply{layoutParams=LinearLayout.LayoutParams(ctx.libDp(48),ctx.libDp(72))}
            else object:FrameLayout(ctx){override fun onMeasure(w:Int,h:Int){
                val width=View.MeasureSpec.getSize(w)
                super.onMeasure(w,View.MeasureSpec.makeMeasureSpec((width*1.5f).toInt(),View.MeasureSpec.EXACTLY))
            }}.apply{layoutParams=LinearLayout.LayoutParams(-1,-2)}
        cover.background=GradientDrawable().apply{setColor(0xff303135.toInt());cornerRadius=ctx.libDp(6).toFloat()}
        cover.clipToOutline=true
        val placeholder=ImageView(ctx).apply{
            setImageResource(app.mpvnova.player.R.drawable.ic_rz_minimal_files)
            setColorFilter(0xff85868a.toInt())
            layoutParams=FrameLayout.LayoutParams(ctx.libDp(36),ctx.libDp(36),Gravity.CENTER)
            contentDescription=null
        }
        val poster=ImageView(ctx).apply{scaleType=ImageView.ScaleType.CENTER_CROP;layoutParams=FrameLayout.LayoutParams(-1,-1);contentDescription=null}
        cover.addView(placeholder);cover.addView(poster);root.addView(cover)
        val title=TextView(ctx).apply{
            textSize=if(list)16f else 13f
            setTextColor(Color.WHITE);typeface=Typeface.DEFAULT_BOLD
            maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END
            gravity=if(list)Gravity.START else Gravity.CENTER
            layoutParams=if(list)LinearLayout.LayoutParams(0,-2,1f).apply{leftMargin=ctx.libDp(12)}
                else LinearLayout.LayoutParams(-1,-2).apply{topMargin=ctx.libDp(7)}
            minHeight=if(list)0 else ctx.libDp(38)
        }
        root.addView(title);root.onFocusChangeListener=View.OnFocusChangeListener{_,focused->if(focused)onFocus()}
        return Holder(root,poster,title)
    }
    override fun onBindViewHolder(holder:Holder,position:Int){
        val card=getItem(position)
        holder.future?.cancel(true)
        val ctx=holder.itemView.context
        val language=androidx.core.os.ConfigurationCompat.getLocales(ctx.resources.configuration).get(0)?.language
        val counts=if(card.collection){
            val movie=when(language){"sk"->"filmov";"cs"->"filmů";else->"movies"}
            val series=when(language){"sk"->"seriálov";"cs"->"seriálů";else->"series"}
            listOfNotNull(if(card.movieCount>0)"${card.movieCount} $movie" else null,if(card.seriesCount>0)"${card.seriesCount} $series" else null).joinToString(" · ")
        }else ""
        holder.title.text=if(counts.isBlank())card.title else card.title+"\n"+counts
        holder.title.maxLines=if(card.collection)3 else 2
        holder.itemView.alpha=if(card.available)1f else 0.62f
        holder.itemView.contentDescription=card.title
        holder.future=LibraryPosters.load(holder.itemView.context,card.poster,holder.poster)
        holder.itemView.setOnClickListener{onPlay(card)}
        holder.itemView.setOnLongClickListener{onMenu(card);true}
    }
    override fun onViewRecycled(holder:Holder){holder.future?.cancel(true);holder.poster.tag=null;holder.poster.setImageDrawable(null);super.onViewRecycled(holder)}
    class Holder(root:View,val poster:ImageView,val title:TextView):RecyclerView.ViewHolder(root){var future:Future<*>?=null}
}
