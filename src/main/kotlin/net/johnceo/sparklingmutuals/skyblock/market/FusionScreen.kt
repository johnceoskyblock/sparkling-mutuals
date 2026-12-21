package net.johnceo.sparklingmutuals.skyblock.market

import net.johnceo.sparklingmutuals.compat.*
import net.minecraft.client.gui.components.Button
import net.johnceo.sparklingmutuals.history.BazaarPrices
import net.johnceo.sparklingmutuals.hud.HudFonts
import net.johnceo.sparklingmutuals.safari.SafariRoster
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean

internal class FusionScreen:Screen(Component.literal("Fusion Planner")) {
    companion object { fun open()=Minecraft.getInstance().smSetScreen(FusionScreen()) }
    private val tabs=listOf("Overview","Fusions","Inventory","Shopping list","Events","Settings")
    private val groups=listOf("All","Forest","Cavern","Icy","Haunted")
    private val searchModes=listOf("Anywhere","Partner","Output")
    private val sorts=listOf("Profit","Partner","Output")
    private var blue=false
    private val gold get()=if(blue)0xFF55FFFF.toInt() else 0xFFFFC94A.toInt()
    private val accent get()=if(blue)0xFF55AAFF.toInt() else 0xFFE8A33A.toInt()
    private val edge get()=if(blue)0xFF30384A.toInt() else 0xFF594731.toInt()
    private val card get()=if(blue)0xFF11141C.toInt() else 0xFF221D17.toInt()
    private val bg get()=if(blue)0xF00B0D13.toInt() else 0xED141210.toInt()
    private val face get()=if(blue)0xFF181B24.toInt() else 0xFF32271C.toInt()
    private val hover get()=if(blue)0xFF222733.toInt() else 0xFF443526.toInt()
    private val selected get()=if(blue)0xFF2F5180.toInt() else 0xFF60441F.toInt()
    private val muted get()=if(blue)0xFF9DA7B8.toInt() else 0xFFAAAAAA.toInt()
    private val mint=0xFF55FF88.toInt()
    private val red=0xFFFF6677.toInt()
    private val panel get()=minOf(width-26,608)
    private val x0 get()=(width-panel)/2
    private val end get()=x0+panel
    private val bottom get()=height-34
    private val narrow get()=panel<482
    private var pages=1
    private val paints=mutableListOf<(GuiGraphicsExtractor,Int,Int)->Unit>()
    private var tip=""
    private fun fill(x:Int,y:Int,w:Int,h:Int,c:Int) {
        paints.add { g,_,_->g.fill(x,y,x+w,y+h,c) }
    }
    private fun frame(x:Int,y:Int,w:Int,h:Int,c:Int=card,line:Int=edge) {
        fill(x,y,w,1,line);fill(x,y+h-1,w,1,line)
        fill(x,y+1,1,h-2,line);fill(x+w-1,y+1,1,h-2,line)
        fill(x+1,y+1,w-2,h-2,c)
    }
    private fun label(t:String,x:Int,y:Int,w:Int=end-x,c:Int=-1,scale:Float=1f) {
        if(w<2 || t.isEmpty())return
        val f=HudFonts.font
        val k=minOf(scale,w.toFloat()/maxOf(1,f.width(t))).coerceAtLeast(.8f)
        val shown=if(f.width(t)*k>w)f.plainSubstrByWidth(t,(w/k).toInt()-f.width("…"))+"…" else t
        paints.add {g,mx,my->
            g.pose().pushMatrix();g.pose().translate(x.toFloat(),y.toFloat());g.pose().scale(k,k)
            g.text(f,shown,0,0,c,false)
            g.pose().popMatrix()
            if(shown!=t && mx in x until x+w && my in y..y+10)tip=t
        }
    }
    private fun icon(s:Shard,x:Int,y:Int) {
        val stack=data.icons[s]
        // Resolve local catalog textures independently of Hunting Box page visits.
        val texture=net.minecraft.resources.Identifier.tryParse("sparkling-mutuals:textures/fusion/${s.id.lowercase(Locale.ROOT)}.png")
            ?.takeIf { minecraft.resourceManager.getResource(it).isPresent }
        paints.add {g,_,_->
            if(texture!=null) {
                //? if >=26.4 {
                /*g.blit(net.minecraft.client.gui.GuiPipeline.TEXTURED,texture,x,y,
                *///? } else {
                g.blit(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED,texture,x,y,
                //? }
                    0f,0f,16,16,1,1,1,1,-1)
            } else if(stack!=null)g.item(stack,x,y) else {
                val color=if(s.safari)gold else muted
                for(i in -6..6) {
                    val half=(6-kotlin.math.abs(i))*2/3
                    g.fill(x+8-half,y+8+i,x+9+half,y+9+i,color)
                    if(half>1)g.fill(x+8-half,y+8+i,x+10-half,y+9+i,-1)
                }
            }
        }
    }
    // Resolve protected narration inside a real Button subclass. Anonymous constructor
    // arguments otherwise emit a protected field read in FusionScreen itself.
    private abstract class PlannerButton(x:Int,y:Int,w:Int,h:Int,label:String,action:()->Unit):
        Button(x,y,w,h,Component.literal(label),{action()},DEFAULT_NARRATION)

    private fun button(label:String,x:Int,y:Int,w:Int,mode:Int=0,h:Int=18,action:()->Unit) {
        val activeTab=mode==2
        val normal=when(mode){1->hover;2->selected;3->card;else->face}
        val line=if(mode in 1..2)accent else edge
        val hot=hover
        val highlight=accent
        val ink=if(mode==4)muted else -1
        addRenderableWidget(object:PlannerButton(x,y,w,h,label,action) {
            //? if >=26.4 {
            /*override fun extractContents(g:GuiGraphicsExtractor) {
                val over=isHovered || isFocused
            *///? } else {
            override fun extractContents(g:GuiGraphicsExtractor,mx:Int,my:Int,delta:Float) {
                val over=isHoveredOrFocused
            //? }
                val color=if(over)highlight else line
                g.fill(x,y,x+w,y+h,color)
                g.fill(x+1,y+1,x+w-1,y+h-1,if(over && !activeTab)hot else normal)
                val f=HudFonts.font
                val k=minOf(1f,(w-6f)/maxOf(1,f.width(label)))
                g.pose().pushMatrix()
                g.pose().translate(x+(w-f.width(label)*k)/2f,y+(h-8*k)/2f)
                g.pose().scale(k,k);g.text(f,label,0,0,if(over)-1 else ink,false);g.pose().popMatrix()
            }
        })
    }
    private fun area(x:Int,y:Int,w:Int,h:Int,description:String,action:()->Unit) {
        addRenderableWidget(object:PlannerButton(x,y,w,h,description,action) {
            //? if >=26.4 {
            /*override fun extractContents(g:GuiGraphicsExtractor) {}
            *///? } else {
            override fun extractContents(g:GuiGraphicsExtractor,mx:Int,my:Int,delta:Float) {}
            //? }
        })
        paints.add {g,mx,my->if(mx in x until x+w && my in y until y+h) {
            g.fill(x+1,y+1,x+w-1,y+h-1,hover);g.fill(x,y,x+2,y+h,accent)
        }}
    }
    private fun paginate(count:Int,perPage:Int):IntRange {
        pages=maxOf(1,(count+perPage-1)/perPage)
        page=page.coerceIn(0,pages-1)
        return page*perPage until minOf(count,(page+1)*perPage)
    }
    private fun metrics(y:Int,vararg values:Pair<String,String>) {
        val w=(panel+5)/3
        values.forEachIndexed { i,(name,value)->
            val x=x0+i*w
            fill(x,y,w-5,32,card);fill(x,y,2,32,accent)
            label(name,x+7,y+4,w-13,gold)
            label(value,x+7,y+16,w-13,-1,1.26f)
        }
    }
    private fun table(y:Int,widths:List<Int>,names:List<String>,count:Int,rh:Int=22,
                      draw:(Int,Int,List<Int>)->Unit) {
        val xs=widths.runningFold(x0,Int::plus)
        val visible=paginate(count,maxOf(1,(bottom-y-17)/rh))
        frame(x0,y,panel,17+visible.count()*rh)
        fill(x0+1,y+1,panel-2,14,0x40000000)
        names.forEachIndexed {i,t->label(t,xs[i]+4,y+4,widths[i]-6,gold)}
        visible.forEachIndexed {i,index->
            val top=y+16+i*rh
            fill(x0+1,top,panel-2,1,edge);draw(index,top,xs)
        }
        if(count==0)label("No matching rows.",x0+6,y+23,panel-12,muted)
    }
    private var tab=0
    private var page=0
    private var group=0
    private var scope=0
    private var sort=0
    private var only=false
    private var safariOnly=false
    private var query=""
    private var input:Shard?=null
    private var detail:Fusion?=null
    private var previousPage=0
    private var status=""
    private var timer=0
    private var lastRefresh=0L
    private var fingerprint=""
    private var cancelled=AtomicBoolean()
    private var busy=false
    private var search:EditBox?=null
    private val session get()=FusionSession.active
    private lateinit var book:FusionBook
    private lateinit var data:FusionSession
    private lateinit var market:FusionMarket
    private data class Row(val label:String,val note:String,val icon:Shard?)
    private val rows=mutableListOf<Row>()
    private var caption=""
    private fun row(label:String,note:String="",icon:Shard?=null) {
        rows.add(Row(label,note,icon))
    }
    private fun money(v:Double?)=if(v==null)"?" else String.format(Locale.US,"%,.2f",v).removeSuffix(".00")
    private fun formula(r:Fusion)="${r.a.count} ${r.a.name} + ${r.b.count} ${r.b.name} → ${r.yieldCount} ${r.out.name}"
    private fun go(t:Int) {
        manual=false;tab=t;page=0;query="";input=null;detail=null;status="";rebuildWidgets()
    }
    private fun back() {
        when {
            manual->{pinned=detail;manual=false;page=0;rebuildWidgets()}
            detail!=null->{detail=null;page=previousPage;rebuildWidgets()}
            input!=null->go(1)
            else->super.onClose()
        }
    }
    override fun onClose()=back()
    override fun removed(){cancelled.set(true)}
    override fun isPauseScreen()=false
    private fun change(step:Int) {
        page=(page+step).coerceIn(0,pages-1)
        rebuildWidgets()
    }
    override fun mouseScrolled(mouseX:Double,mouseY:Double,horizontalAmount:Double,verticalAmount:Double):Boolean {
        if(verticalAmount==0.0)return false
        if(tab==4) {
            val next=(eventOffset-verticalAmount*33).coerceIn(0.0,eventLimit.toDouble())
            if(next!=eventOffset){eventOffset=next;rebuildWidgets()}
            return true
        }
        change(if(verticalAmount>0)-1 else 1)
        return true
    }
    private fun state():String {
        val q=BazaarPrices.guidanceQuotes
        return "${session?.hashCode()}:${session?.revision}:${session?.saveFailed}:${FusionSession.catalog.isDone}:${q?.serverAt}:${q?.quotes?.values?.firstOrNull()?.freshAt(System.currentTimeMillis())}"
    }
    override fun tick() {
        if(timer++%20==0) {
            val now=System.currentTimeMillis()
            if(session?.auto==true && now-lastRefresh>=60000L) {
                lastRefresh=now
                BazaarPrices.ensureGuidanceFresh()
            }
            if(state()!=fingerprint){if(!busy)status="";rebuildWidgets()}
        }
    }
    override fun init() {
        paints.clear();rows.clear();search=null;pages=1;fingerprint=state()
        frame(x0-8,5,panel+16,height-10,bg,accent)
        label("Sparkling Mutuals",x0,16,94,gold)
        label("/  Fusion Planner",x0+96,16,if(narrow)panel-153 else 108)

        if(!narrow) {
            paints.add { g,_,_->
                val age=BazaarPrices.guidanceQuotes?.let { ((System.currentTimeMillis()-it.serverAt)/1000).coerceAtLeast(0) }
                val text="Bazaar · "+(age?.let { "${it}s ago" } ?: "waiting")
                g.text(HudFonts.font,HudFonts.font.plainSubstrByWidth(text,89),end-228,16,muted,false)
            }
            button("Hunting Box",end-72,11,72){go(2)}
        }
        button("Refresh",end-if(narrow)52 else 130,11,52){
            BazaarPrices.ensureGuidanceFresh();status="Requested prices · 60s cooldown";rebuildWidgets()
        }
        tabs.forEachIndexed { i,t->
            val w=(panel+3)/6
            button(if(narrow && i==3)"Shopping" else t,x0+i*w,34,if(i==5)panel-i*w else w-3,if(i==tab)2 else 4){go(i)}
        }
        val future=FusionSession.catalog
        val loaded=if(future.isCompletedExceptionally)null else future.getNow(null)
        val owner=session
        var note="Esc to go back"
        if(loaded==null || owner==null) {
            label(when {
                future.isCompletedExceptionally->"Could not load bundled recipes · reinstall Sparkling Mutuals"
                loaded==null->"Reading recipes…"
                else->"Open your Hunting Box on SkyBlock to confirm your profile."
            },x0,68,panel,gold)
        } else {
            book=loaded;data=owner;market=data.market(book)
            note=when {
                data.saveFailed->"Stock save failed · check disk access"
                market.sells.isEmpty()->"Prices missing or stale · refresh"
                data.plan.isNotEmpty() && data.basedOn!=market->"Plan stale · check stock and prices"
                data.cachedCount>0->"${data.cachedCount} saved counts · revisit pages to refresh"
                data.lastScan==0L->"Visit Hunting Box pages to scan stock"
                else->"Cached box · ${data.pages.size}/${data.totalPages.takeIf { it>0 } ?: "?"} pages · ${market.sells.size} prices · Esc to go back"
            }
            val r=detail
            if(r!=null)routeDetails(r) else when(tab) {
                0->overview()
                1,2->browse()
                3->shopping()
                4->watch()
                else->settings()
            }
        }
        val y=bottom+5
        if(pages>1) {
            button("‹",x0,y,18){change(-1)}
            label("${page+1} / $pages",x0+23,y+5,47)
            button("›",x0+71,y,18){change(1)}
        }
        val left=x0+if(pages>1)95 else 0
        label(if((tab==0 && detail==null) || status.isBlank())note else status,left,y+5,end-left-126,muted)
        button(if(blue)"Style: Settings" else "Style: History",end-122,y,82){blue=!blue;rebuildWidgets()}
        button("Back",end-36,y,36){back()}
    }
    private fun gain(v:Double?)=(if(v!=null && v>0)"+" else "")+money(v)
    private fun ink(v:Double?)=when { v==null->muted;v<0->red;else->mint }
    private fun overview() {
        val value=market.price(data.plan)
        val direct=market.stock.entries.sumOf { (s,n)->(market.sells[s] ?: 0.0)*n }
        val partial=market.stock.any { it.value>0 && it.key !in market.sells }
        fill(x0,58,panel,34,card);fill(x0,58,2,34,accent)
        val bw=if(narrow)68 else 90
        label("Extra profit vs. direct sale",x0+7,63,panel-2*bw-20,gold)
        label(gain(value?.gain)+" coins",x0+7,75,panel-2*bw-20,ink(value?.gain),1.32f)
        button(if(busy)"Cancel" else "Generate plan",end-2*bw-10,66,bw,1){generate()}
        button("Explore fusions",end-bw-6,66,bw){go(1)}
        label(status.ifBlank { "Generate checks ${book.routes.size} recipes. Edit stock in Inventory and budget in Settings." },x0,97,panel,gold)
        metrics(110,(if(partial)"Direct sale (partial)" else "Direct sale") to money(direct),
            "Net with plan" to money(value?.let {direct+it.gain}),"Shopping cost" to money(value?.spend))
        val routes=market.breakdown(data.plan)
        val purchases=value?.missing.orEmpty().entries.toList()
        val side=if(narrow)0 else panel*31/100
        val w=panel-side-if(narrow)0 else 6
        val top=if(height<248)142 else 148
        frame(x0,top,w,bottom-top)
        label("Your fusion plan",x0+6,top+8,93,gold)
        label("[${routes.size} routes]",x0+104,top+8,w-175,muted)
        button("Edit plan ›",x0+w-67,top+3,63,3){go(1)}
        if(narrow)button("Shop",x0+w-112,top+3,42){go(3)}
        val visible=paginate(maxOf(routes.size,if(narrow)0 else purchases.size),maxOf(1,(bottom-top-39)/25))
        if(routes.isEmpty())label("Generate a plan or add a fusion to get started.",x0+6,top+32,w-12,muted)
        else {
            val headings=listOf("Fusion route","Batches","To buy","Extra profit")
            val offsets=listOf(5,w*40/100,w*55/100,w*72/100,w-3)
            fill(x0+1,top+24,w-2,14,0x44000000)
            headings.forEachIndexed { i,t->label(t,x0+offsets[i],top+27,offsets[i+1]-offsets[i]-3,gold) }
            for((i,entry) in routes.withIndex()) {
                val (r,n,delta,cost)=entry
                if(i !in visible)continue
                val y=top+39+(i-visible.first)*25
                area(x0+1,y,w-2,25,formula(r)){inspect(r)}
                icon(r.a,x0+4,y+4)
                label("${r.a.name} → ${r.out.name}",x0+23,y+3,offsets[1]-26)
                label("+ ${r.b.name}",x0+23,y+14,offsets[1]-26,muted)
                label(n.toString(),x0+offsets[1],y+8,offsets[2]-offsets[1]-3)
                label(money(cost),x0+offsets[2],y+8,offsets[3]-offsets[2]-3)
                label(gain(delta)+" ›",x0+offsets[3],y+8,w-offsets[3]-4,ink(delta))
            }
        }
        if(side>0) {
            val x=end-side
            frame(x,top,side,bottom-top)
            label("Shopping list [${purchases.size}]",x+6,top+8,side-49,gold)
            button("View",end-40,top+3,36,3){go(3)}
            if(purchases.isEmpty())label(if(value==null)"Check plan limits" else "No purchases needed",x+6,top+32,side-12,muted)
            visible.forEachIndexed { i,index->purchases.getOrNull(index)?.let { (s,n)->
                val y=top+28+i*25
                icon(s,x+5,y+3);label(s.name,x+25,y+3,side-31)
                label("× $n · ${money(market.buys[s]?.times(n))}",x+25,y+14,side-31,muted)
            }}
        }
    }
    private fun generate() {
        if(busy){cancelled.set(true);busy=false;status="Cancelled · plan retained";rebuildWidgets();return}
        if(market.sells.isEmpty() || market.stock.values.none { it>0 }) {status="Scan stock and refresh prices first";return}
        val snapshot=market
        val owner=data
        val token=AtomicBoolean()
        cancelled=token;busy=true;status="Evaluating all direct recipes…"
        rebuildWidgets()
        CompletableFuture.supplyAsync {snapshot.solve(book,token::get)}.whenComplete { result,error->
            Minecraft.getInstance().execute {
                if(!token.get()) {
                    busy=false
                    status=when {
                        error!=null || session!==owner || owner.market(book)!=snapshot->"Inputs changed or solver failed · plan retained"
                        snapshot.price(result.first)==null->"Invalid result · plan retained"
                        result.first.isEmpty() && snapshot.sells.size<book.items.size && owner.plan.isNotEmpty()->"Partial prices · plan retained"
                        else->{
                            owner.plan=result.first;owner.basedOn=snapshot;owner.checked.clear()
                            if(result.second)"Optimal for priced routes" else "Best found · priced routes only"
                        }
                    }
                    rebuildWidgets()
                }
            }
        }
    }
    private fun inspect(r:Fusion){pinned=null;manual=false;previousPage=page;page=0;detail=r;status="";rebuildWidgets()}
    private fun modify(r:Fusion,n:Long) {
        if(busy)return
        val next=data.plan.toMutableMap()
        val count=(next[r] ?: 0)+n
        if(count<=0)next.remove(r) else next[r]=count
        if(n>0 && market.price(next)==null){status="Check prices, reserves, stock and budget";rebuildWidgets();return}
        data.plan=next;data.basedOn=market;data.checked.clear();status="Plan updated";rebuildWidgets()
    }
    private fun browse() {
        val inv=tab==2
        label(if(inv)"Hunting Box inventory" else "Safari recipes (37)",x0,64,panel-110,gold)
        button("View plan (${data.plan.size})",end-94,57,94){go(0)}
        frame(x0,79,panel,28)
        val w=if(inv)112 else minOf(84,panel/5)
        val start=end-w*(if(inv)1 else 4)-4
        search=EditBox(font,x0+6,85,start-x0-12,16,Component.literal("Search shards")).apply {
            value=query;setMaxLength(48)
            setHint(Component.literal(if(inv)"Search shards…" else "Shard, partner or output"))
            setResponder {
                query=it;page=0
                minecraft.schedule { if(minecraft.smScreen===this@FusionScreen && detail==null && tab in 1..2) {
                    rebuildWidgets();setFocused(search);search?.moveCursorToEnd(false)
                } }
            }
            addRenderableWidget(this)
        }
        fun filter(i:Int,t:String,f:()->Unit)=button(t,start+i*w,84,w-3){f();page=0;rebuildWidgets()}
        if(inv) {
            filter(0,if(safariOnly)"[✓] Safari shards only" else "[ ] Safari shards only"){safariOnly=!safariOnly}
            val matches=book.items.filter { (!safariOnly || it.safari) && it.name.contains(query,true) }
                .sortedWith(compareByDescending<Shard> { market.have(it)>0 }.thenBy { it.name })
            label("${matches.size} shards · Hidden reserves stock and excludes it from plans.",x0,112,panel,muted)
            val u=(panel-76)/10
            val widths=listOf(u*4,u*2,u*2,u*2,panel-u*10)
            table(125,widths,listOf("Shard","Owned","Unit price","Net sale","Planner visibility"),matches.size) { i,y,x->
                val s=matches[i];val n=market.stock[s]
                icon(s,x0+4,y+3);label(s.name,x0+24,y+7,widths[0]-26)
                label(n?.toString() ?: "?",x[1]+4,y+7,u*2-7)
                label(money(market.sells[s]),x[2]+4,y+7,u*2-7)
                label(money(n?.let {market.sells[s]?.times(it)}),x[3]+4,y+7,u*2-7,mint)
                button(if(s in data.hidden)"Hidden" else "Shown",x[4]+4,y+2,widths[4]-9,if(s in data.hidden)4 else 0){
                    if(!data.hidden.add(s))data.hidden.remove(s)
                    status="";rebuildWidgets()
                }
            }
            return
        }
        filter(0,searchModes[scope]+" ▾"){scope=(scope+1)%3}
        filter(1,(if(group==0)"All biomes" else groups[group])+" ▾"){group=(group+1)%groups.size;input=null}
        filter(2,if(only)"[✓] Owned" else "[ ] Owned"){only=!only}
        filter(3,"Reset"){query="";only=false;input=null;group=0;scope=0;sort=0}
        val a=input
        fun matches(r:Fusion)=(!only || (market.have(r.a)>=r.a.count && market.have(r.b)>=r.b.count+if(r.a==r.b)r.a.count else 0)) &&
            (query.isBlank() || scope==0 && r.a.name.contains(query,true) || scope!=2 && r.b.name.contains(query,true) || scope!=1 && r.out.name.contains(query,true))
        if(a==null) {
            label("SkyShards · ${String.format(Locale.US,"%,d",book.routes.size)} unique input pairs and outcomes",x0,113,panel,muted)
            val tiles=SafariRoster.all.mapNotNull { c->
                if(group!=0 && c.biome.label!=groups[group])return@mapNotNull null
                val s=book.items.first { it.name==c.name }
                val count=book.byInput[s].orEmpty().count(::matches)
                if(count==0)null else Triple(s,c.biome.label,count)
            }
            val cols=if(panel>=480)3 else 2
            val tw=(panel+4)/cols
            if(tiles.isEmpty())label("No matching recipes. Try Reset.",x0,134,panel,muted)
            paginate(tiles.size,cols*maxOf(1,(bottom-124)/33)).forEachIndexed { j,index->
                val (s,biome,n)=tiles[index]
                val x=x0+j%cols*tw;val y=126+j/cols*33
                frame(x,y,tw-4,30,face)
                area(x,y,tw-4,30,s.name){input=s;page=0;rebuildWidgets()}
                icon(s,x+5,y+7);label(s.name,x+25,y+5,tw-64)
                label("$biome · ${market.stock[s] ?: "?"} owned",x+25,y+17,tw-33,muted)
                label("$n ›",x+tw-38,y+6,31,gold)
            }
        } else {
            val choices=book.byInput[a].orEmpty().filter(::matches).map { it to market.price(mapOf(it to 1L),false)?.gain }
            val sorted=when(sort) {
                0->choices.sortedByDescending { it.second }
                1->choices.sortedBy { it.first.b.name }
                else->choices.sortedBy { it.first.out.name }
            }
            button("‹ All shards",x0,110,69){input=null;page=0;rebuildWidgets()}
            label("${a.name}   [${choices.size} recipes]",x0+76,115,panel-153,gold)
            button(sorts[sort]+" ▾",end-74,110,74){sort=(sort+1)%3;page=0;rebuildWidgets()}
            val u=(panel-48)/12
            val widths=listOf(u*3,u*3,u*3,u*3,panel-12*u)
            table(132,widths,listOf("Safari input","Partner","Output","Extra / fusion",""),sorted.size){ i,y,x->
                val (r,v)=sorted[i]
                area(x0,y,panel,22,formula(r)){inspect(r)}
                listOf(r.a,r.b,r.out).forEachIndexed { j,s->
                    val off=if(narrow)4 else 22
                    if(!narrow)icon(s,x[j]+4,y+3)
                    label("${if(j==2)r.yieldCount else s.count} × ${s.name}",x[j]+off,y+7,3*u-off-2)
                }
                label(gain(v),x[3]+4,y+7,3*u-6,ink(v))
                label("Details ›",x[4]+2,y+7,widths[4]-5,gold)
            }
        }
    }
    private fun shopping() {
        label("Shopping checklist",x0,64,panel-110,gold)
        button("‹ Back to plan",end-92,57,92){go(0)}
        val total=market.price(data.plan) ?: run {label("Check prices, budget and stock.",x0,84);return}
        val list=total.missing.entries.toList()
        label("Bazaar copies the missing quantity and opens search. Check off purchases manually.",x0,80,panel,muted)
        val left=list.filter { it.key !in data.checked }
        metrics(94,"Total" to money(total.spend),"Still to buy" to money(left.sumOf { it.value*market.buys.getValue(it.key) }),
            "Items checked" to "${list.size-left.size} / ${list.size}")
        if(list.isEmpty()){label("No purchases required for this plan.",x0,142,panel,muted);return}
        val u=(panel-106)/10
        table(133,listOf(46,4*u,2*u,2*u,2*u,panel-46-10*u),listOf("Checked","Ingredient","Missing","Unit cost","Total",""),list.size){ i,y,x->
            val (s,n)=list[i];val unit=market.buys.getValue(s)
            button(if(s in data.checked)"✓" else "",x0+11,y+2,19,if(s in data.checked)2 else 0){
                if(!data.checked.add(s))data.checked.remove(s);rebuildWidgets()
            }
            icon(s,x[1]+3,y+3);label(s.name,x[1]+22,y+7,4*u-25)
            label(n.toString(),x[2]+4,y+7,2*u-6)
            label(money(unit),x[3]+4,y+7,2*u-6)
            label(money(unit*n),x[4]+4,y+7,2*u-6)
            button("Bazaar ›",x[5]+3,y+2,53){
                if(session===data && data.market(book).price(data.plan)?.missing?.get(s)==n) {
                    minecraft.keyboardHandler.clipboard=n.toString()
                    minecraft.smSetScreen(null)
                    minecraft.connection?.sendCommand("bz ${s.name} Shard")
                }
            }
        }
    }
    private fun events() {
        caption="Speculative timing · manual routes · check live prices"
        fun event(name:String,shards:String,vararg steps:String) {
            for(item in shards.split("/")) {
                val s=book.items.find { it.name==item }
                row("$name · $item",(if(steps.isEmpty())"Sell directly" else "Fuse then sell")+" · owned ${market.stock[s] ?: "?"}",s)
            }
            steps.forEachIndexed { i,line->row("  ${i+1}. $line") }
        }
        event("Mining Fiesta","Flitter/Snoozle")
        event("Mining Fiesta","Quartzfang","3× (5 Cavernfish + 5 Chill → 2 Troglobyte)","5 Troglobyte + 5 Cavernfish → 2 Quartzfang · 1 spare Troglobyte")
        event("Mining Fiesta","Stoneworm","2 Chuckwalla + 5 Cod or Verdant → 1 Stoneworm","Or 5 Rockmite + 5 Cod, Verdant or Solar → 1 Stoneworm")
        event("Fossil Dye Vincent","Scrappy")
        event("Treasure Dye Vincent","Maggot","5 Honeybug + 5 Litterbug or Field Mouse → 2 Maggot","Or 5 Litterbug + 5 Field Mouse → 2 Maggot")
        event("Diana","Dodo","3× (5 Parakeet or Bluebird + 2 Titanoboa → 2 Condor)","5 Condor + 2 Titanoboa → 2 Dodo · 1 spare Condor")
        event("Mythos Ritual","Doomspiral/Hideyho")
        event("Before Mythos Ritual","Minos Hunter","5 Areita + 5 Cod, Verdant or Solar → 1 Minos Hunter")
        event("Marina","Giant Water Bug","5 Troodon + 5 Cod, Verdant or Solar → 1 Giant Water Bug")
        event("Aatrox","Wild Hog","5× (5 Strongarm + 5 Cod, Verdant or Solar → 1 Honeyhog)","5 Honeyhog + 5 Groundhog → 2 Wild Hog")
        event("Cole","Nilbog","5 Gimmiegold + 2 Titanoboa or Nessie → 2 Nilbog")
        event("Combat mayor / updates","Hideonring","5 Hideonfloor or Hideonwall + 2 Shellwise → 2 Hideonring")
        val lunar="LunarRise (possible future game update)"
        event(lunar,"Foxtrot")
        event(lunar,"Pandarai","5 Fluffling, Mochibear or Bambuleaf + 2 Shellwise → 2 Pandarai")
        row("Outside Fiesta · Woodlouse (Cole), Lizard King","Watch only · Shellwise below 30k, Invisibug below 10k")
    }
    private fun settings() {
        label("Planner settings",x0,62,panel,gold)
        val dy=minOf(30,(bottom-102)/6)
        frame(x0,75,panel,dy*6+5)
        val sx=x0+panel/2
        label("Purchase method",x0+9,82,panel/2-10)

        val fields=listOf(data.budget/1e6,data.tax,data.cut).mapIndexed { i,v->
            val y=77+(i+1)*dy
            val name=listOf("Budget in millions","Sales tax %","Sell order undercut %")[i]
            label(name,x0+9,y+5,panel/2-10)
            addRenderableWidget(EditBox(font,sx,y+1,minOf(140,panel/2-10),16,Component.literal(name)).apply {
                value=java.math.BigDecimal.valueOf(v).stripTrailingZeros().toPlainString()
            })
        }
        fun save():Boolean {
            val values=fields.map { it.value.toDoubleOrNull() ?: Double.NaN }
            if(values.any { !it.isFinite() || it<0 } || values[0]>1e6 || values.drop(1).any { it>=100 }) {
                status="Invalid budget or percentage";return false
            }
            data.budget=values[0]*1e6;data.tax=values[1];data.cut=values[2]
            status="Settings applied";return true
        }
        button(if(data.orders)"Buy order ▾" else "Insta-buy ▾",sx,77,minOf(140,panel/2-10)){if(save()){data.orders=!data.orders;rebuildWidgets()}}
        button(if(data.ownedOnly)"✓" else "",x0+9,77+dy*4,18){if(save()){data.ownedOnly=!data.ownedOnly;rebuildWidgets()}}
        label("Use owned ingredients only",x0+34,82+dy*4)
        button(if(data.auto)"✓" else "",x0+9,77+dy*5,18){if(save()){data.auto=!data.auto;rebuildWidgets()}}
        label("Refresh Bazaar prices every 60 seconds",x0+34,82+dy*5)
        button(if(busy)"Cancel" else "Generate plan",x0,84+dy*6,85,1){if(save())generate()}
        button("Apply",x0+90,84+dy*6,51){if(save())rebuildWidgets()}
        label("Base yields · outputs sold directly",x0+150,89+dy*6,panel-155,muted)
    }
    private var eventOffset=0.0
    private var eventLimit=0
    private fun watch() {
        events()
        label("Event watchlist",x0,63,panel-115,gold)
        button("Manage inventory ›",end-111,57,111){go(2)}
        label(caption,x0,80,panel,muted)
        val top=95
        val viewport=(bottom-top-1).coerceAtLeast(1)
        val textWidth=panel-38
        val f=HudFonts.font
        fun wrap(text:String):List<String> {
            val lines=mutableListOf<String>()
            var remaining=text.trim()
            while(remaining.isNotEmpty()) {
                val part=f.plainSubstrByWidth(remaining,textWidth)
                val cut=if(part.length==remaining.length)part.length else
                    part.lastIndexOf(' ').takeIf { it>0 } ?: part.length.coerceAtLeast(1)
                lines.add(remaining.take(cut))
                remaining=remaining.drop(cut).trimStart()
            }
            return lines
        }
        data class Entry(val row:Row,val title:List<String>,val notes:List<String>,val inline:Boolean,val height:Int)
        val entries=rows.map { r->
            val inline=r.note.isNotEmpty() && f.width(r.label)+f.width(r.note)+14<=textWidth
            val title=wrap(r.label)
            val notes=wrap(r.note)
            val lines=title.size+if(inline)0 else notes.size
            Entry(r,title,notes,inline,10+12*lines)
        }
        val content=entries.sumOf { it.height }
        eventLimit=maxOf(0,content-viewport)
        eventOffset=eventOffset.coerceIn(0.0,eventLimit.toDouble())
        frame(x0,top-1,panel,viewport+2)
        paints.add { g,_,_->g.enableScissor(x0+1,top,end-1,top+viewport) }
        var y=top-eventOffset.toInt()
        for(e in entries) {
            val r=e.row
            if(y>=top+viewport)break
            if(y+e.height>top) {
                if(r.note.isNotEmpty())fill(x0+1,y,panel-9,e.height,face)
                r.icon?.let { icon(it,x0+4,y+3) }
                e.title.forEachIndexed { i,line->
                    label(line,x0+25,y+7+i*12,textWidth,if(r.note.isEmpty())muted else gold)
                }
                val color=if(r.note.startsWith("Sell"))mint else -1
                if(e.inline)label(r.note,end-13-f.width(r.note),y+7,f.width(r.note),color)
                else e.notes.forEachIndexed { i,line->
                    label(line,x0+25,y+7+(e.title.size+i)*12,textWidth,color)
                }
            }
            y+=e.height
        }
        paints.add { g,_,_->g.disableScissor() }
        if(eventLimit>0) {
            val thumb=(viewport*viewport/content).coerceIn(minOf(12,viewport),viewport)
            fill(end-6,top,4,viewport,edge)
            fill(end-6,top+(viewport-thumb)*eventOffset.toInt()/eventLimit,4,thumb,accent)
        }
    }
    private var manual=false
    private var pinned:Fusion?=null
    private fun routeDetails(r:Fusion) {
        if(manual){manualDetails(r);return}
        val options=book.byInput[r.a].orEmpty().filter { it.out==r.out }
        val fixed=data.plan-r
        val choice=market.bestPartner(book,data.plan,r,pinned)
        val target=choice?.route ?: pinned ?: market.bestPartner(book,emptyMap(),r)?.route ?: r
        val solo=market.bestPartner(book,emptyMap(),r,target)
        val n=choice?.batches ?: solo?.batches ?: 1L
        val base=if(choice!=null)market.price(fixed) else null
        val rows=market.ingredients(target,n,base)
        val preview=market.copy(hidden=emptySet()).price(mapOf(target to n),false)
        val profit=choice?.gain ?: preview?.gain
        val w=minOf(panel,422)
        val x=(width-w)/2
        val h=minOf(209,bottom-58)
        val y=58+(bottom-58-h)/2
        val step=(h-92)/5
        frame(x,y,w,h,card,accent)
        val title=when {
            pinned!=null -> "Selected recipe"
            choice==null -> "Recipe preview"
            choice.gain<=0 -> "Best available · sell directly"
            else -> "Best option"
        }
        label(title,x+8,y+8,w-119,gold)
        if(options.size>1) {
            val index=options.indexOf(target)
            fun cycle(by:Int){pinned=options[(index+by+options.size)%options.size];rebuildWidgets()}
            button("<",x+w-112,y+3,17){cycle(-1)}
            button("${index+1}/${options.size}",x+w-94,y+3,46){pinned=null;rebuildWidgets()}
            button(">",x+w-47,y+3,17){cycle(1)}
        }
        button("×",x+w-25,y+3,20){back()}
        icon(target.out,x+7,y+23)
        label("${n*target.yieldCount} ${target.out.name} · $n batch"+if(n==1L)"" else "es",x+27,y+27,w-155)
        label(profit?.let { gain(it)+" coins" } ?: "Price unavailable",x+w-126,y+27,120,ink(profit))
        rows.forEachIndexed { i,row->
            val top=y+42+i*step
            val buy=if(row.missing==0L)"No purchase" else "Buy ${row.missing} · "+(row.cost?.let { money(it) } ?: "unpriced")
            label("${row.need} ${row.shard.name} · use ${row.owned}",x+8,top,w*55/100-8)
            label(buy,x+w*55/100,top,w*45/100-6,if(row.missing>0)gold else muted)
        }
        val cost=if(rows.any { it.cost==null })"unpriced" else money(rows.sumOf { it.cost!! })
        label("Shopping $cost · Net sale "+(market.sells[target.out]?.let { money(it*n*target.yieldCount) } ?: "unpriced"),x+8,y+42+2*step,w-16,muted)
        val standalone=solo?.gain ?: preview?.gain
        val delta=choice?.let { market.price(data.plan)?.let { old->base!!.gain+choice.gain-old.gain } }
        label("Standalone "+(standalone?.let { gain(it) } ?: "unpriced")+" · Plan change "+(delta?.let { gain(it) } ?: "unavailable"),x+8,y+42+3*step,w-16,muted)
        val reason=when {
            choice==null -> market.blocker(target,fixed) ?: "Review plan reservations"
            choice.gain<=0 -> "Selling directly earns as much or more"
            delta!=null && delta<0 -> "Replacing this route reduces plan profit"
            r in data.plan -> "Replaces this route · other batches stay reserved"
            else -> "Other batches stay reserved"
        }
        label(reason,x+8,y+42+4*step,w-16,if(choice==null || choice.gain<=0)gold else muted)
        val actions=y+h-45
        if(choice!=null && choice.gain>0) {
            button(if(pinned==null)"Use best option" else "Use this option",x+8,actions,99,1){
                if(busy || session!==data || data.market(book)!=market) {
                    status="Plan or prices changed · review again";rebuildWidgets()
                } else {
                    val old=market.price(data.plan)?.missing.orEmpty()
                    val next=market.price(choice.plan)!!.missing
                    data.checked.removeAll { it !in next || old[it]!=next[it] }
                    data.plan=choice.plan;data.basedOn=market
                    go(3)
                }
            }
        }
        highlightToggle(target,x+8,y+h-23,w-16)
        button("Manual",x+w-63,actions,55){manual=true;detail=target;pinned=target;page=0;rebuildWidgets()}
        if(r in data.plan)button("Remove",x+w-123,actions,56){modify(r,-data.plan.getValue(r));back()}
    }
    private fun highlightToggle(target:Fusion,x:Int,y:Int,w:Int) {
        val on=data.highlighted==target
        val mark=if(on)"[✓]" else "[ ]"
        button("$mark Highlight shards in Fusion Box · ${target.a.name} + ${target.b.name}",x,y,w,if(on)2 else 0){
            if(session===data)data.highlighted=if(on)null else target
            rebuildWidgets()
        }
    }
    private fun manualDetails(r:Fusion) {
        val w=minOf(panel,410);val x=(width-w)/2
        frame(x,58,w,bottom-58,card,accent)
        highlightToggle(r,x+6,61,w-35)
        button("×",x+w-24,61,19){back()}
        val v=market.price(mapOf(r to 1L),false)
        val planned=data.plan.getOrDefault(r,0L)
        val n=market.capacity(data.plan,r)
        icon(r.out,x+7,81)
        label(r.out.name,x+28,84,w-131,-1,1.2f)
        label(gain(v?.gain)+" coins",x+w-101,85,94,ink(v?.gain))
        fill(x+6,102,w-12,19,face);label(formula(r),x+11,108,w-22)
        label("$planned planned · $n more available · net sale ${money(v?.revenue)}",x+8,127,w-16,muted)
        label("Forgone ${money(v?.forgone)} · purchases ${money(v?.spend)}",x+8,139,w-16,muted)
        val list=listOf(r.a,r.b).distinct()
        val others=book.byInput[r.a].orEmpty().filter { it.out==r.out && it!=r }
        val delta=market.price(data.plan+(r to planned+1))?.let { it.gain-(market.price(data.plan)?.gain ?: 0.0) }
        val lines=list.map { s->"${s.name} · use ${v?.used?.get(s) ?: 0} · missing ${v?.missing?.get(s) ?: 0} · buy ${money(market.buys[s])} each" }+
            "Next batch impact   ${money(delta)}"+others.map { "Alternative · ${it.b.name} · ${gain(market.price(mapOf(it to 1L),false)?.gain)}" }
        paginate(lines.size,maxOf(1,(bottom-178)/18)).forEachIndexed { i,index->
            val y=152+i*18
            val alt=others.getOrNull(index-list.size-1)
            if(alt!=null)area(x+5,y,w-10,18,lines[index]){detail=alt;page=0;rebuildWidgets()}
            label(lines[index]+if(alt!=null)" ›" else "",x+8,y+5,w-16,if(alt==null)-1 else gold)
        }
        val y=bottom-23
        button("+ 1",x+6,y,38,1){modify(r,1)}
        button("+ Max",x+47,y,45){if(n>0)modify(r,n) else {status="No more affordable batches";rebuildWidgets()}}
        button("− 1",x+95,y,38){if(planned>0)modify(r,-1)}
        button("Remove",x+136,y,50){if(planned>0)modify(r,-planned)}
        if(r.b.safari && r.a!=r.b)button("Swap",x+w-52,y,46){detail=r.reverse();page=0;rebuildWidgets()}
    }
    //? if >=26.4 {
    /*override fun extractRenderState(g:GuiGraphicsExtractor) {
        val mouseX=g.mouseX();val mouseY=g.mouseY()
    *///? } else {
    override fun extractRenderState(g:GuiGraphicsExtractor,mouseX:Int,mouseY:Int,delta:Float) {
    //? }
        g.fill(0,0,width,height,0x74000000)
        tip=""
        paints.forEach { it(g,mouseX,mouseY) }
        //? if >=26.4 {
        /*super.extractRenderState(g)
        *///? } else {
        super.extractRenderState(g,mouseX,mouseY,delta)
        //? }
        if(tip.isNotEmpty()) {
            val y=if(mouseY>height/2)12 else height-25
            g.fill(x0,y,end,y+16,card)
            g.text(HudFonts.font,HudFonts.font.plainSubstrByWidth(tip,panel-8),x0+4,y+4,gold,false)
        }
    }
}
