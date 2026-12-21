package net.johnceo.sparklingmutuals.skyblock.market

import net.johnceo.sparklingmutuals.config.ConfigStorage
import net.johnceo.sparklingmutuals.safari.SafariRules
import net.johnceo.sparklingmutuals.history.BazaarPrices
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.item.ItemStack
import java.util.concurrent.CompletableFuture

internal class FusionSession {
    private val restored=mutableSetOf<Shard>()
    val cachedCount get()=restored.size
    private var initial:CompletableFuture<String>?=null
    private var store:SavedHuntingBoxStore?=null
    @Volatile var saveFailed=false
        private set

    private val credited=mutableMapOf<Shard,Long>()

    fun restore(raw:String,book:FusionBook) {
        val byId=book.items.associateBy { it.id }
        for(line in raw.lineSequence()) {
            val shard=byId[line.substringBefore('=')] ?: continue
            val value=line.substringAfter('=',"")
            val count=value.substringBefore(':').toLongOrNull() ?: continue
            val credit=value.substringAfter(':',"0").toLongOrNull() ?: 0L
            if(count in 0..Int.MAX_VALUE.toLong() && counts.putIfAbsent(shard,count)==null) {
                restored.add(shard)
                if(credit in 1..count)credited[shard]=credit
            }
        }
        revision++
    }

    fun snapshot()=counts.entries.joinToString("\n") { (s,n)->"${s.id}=$n"+(credited[s]?.let { ":$it" } ?: "") }

    fun record(s:Shard,n:Long):Boolean {
        val changed=counts.put(s,n)!=n || credited.containsKey(s)
        credited.remove(s)
        if(changed)checked.remove(s)
        if(restored.remove(s) || changed)revision++
        return changed
    }

    val counts=mutableMapOf<Shard,Long>()
    val icons=mutableMapOf<Shard,ItemStack>()
    val hidden=mutableSetOf<Shard>()
    val checked=mutableSetOf<Shard>()
    var highlighted:Fusion?=null
    var plan=emptyMap<Fusion,Long>()
    var basedOn:FusionMarket?=null
    var budget=0.0
    var tax=1.25
    var cut=0.0
    var orders=false
    var ownedOnly=false
    var auto=true
    var lastScan=0L
    val pages=mutableSetOf<Int>()
    var totalPages=0
    var revision=0
    fun matchesScope(scope:MarketScope)=profiles[scope]===this
    private val pending=ArrayDeque<Pair<String,Long>>()
    val transactions=FusionTransactions()

    private fun save(worker:java.util.concurrent.Executor) {
        val file=store ?: return
        val raw=snapshot()
        worker.execute { saveFailed=!file.write(raw) }
    }

    fun receive(book:FusionBook,line:String,now:Long):Boolean {
        val deposit=transactions.deposit(book,line)
        if(deposit!=null) {
            val (s,n)=deposit
            val available=credited[s] ?: 0L
            val matched=minOf(available,n)
            if(available>matched)credited[s]=available-matched else credited.remove(s)
            // Persist consumed credit even when the visible count stays the same.
            return applyChanges(mapOf(s to n-matched)) || matched>0
        }
        val changes=transactions.parse(book,line,now)
        val dirty=applyChanges(changes)
        for((s,delta) in changes) {
            val balance=((credited[s] ?: 0L)+delta).coerceIn(0L,counts[s] ?: 0L)
            if(balance==0L)credited.remove(s) else credited[s]=balance
        }
        return dirty
    }

    fun applyChanges(changes:Map<Shard,Long>):Boolean {
        var dirty=false
        for((shard,delta) in changes) {
            if(delta==0L || delta<0 && shard !in counts)continue
            val next=((counts[shard] ?: 0L)+delta).coerceIn(0L,Int.MAX_VALUE.toLong())
            if(counts.put(shard,next)!=next) {
                checked.remove(shard)
                revision++
                dirty=true
            }
        }
        return dirty
    }

    fun market(book:FusionBook):FusionMarket {
        val quotes=BazaarPrices.guidanceQuotes?.quotes.orEmpty()
        val now=System.currentTimeMillis()
        val fresh=book.items.mapNotNull { s->quotes[s.id]?.takeIf { it.freshAt(now) }?.let { s to it } }.toMap()
        return FusionMarket(counts.toMap(),hidden.toSet(),fresh.mapValues { it.value.ask*(1-tax/100)*(1-cut/100) },
            fresh.mapValues { if(orders)it.value.bid else it.value.ask },budget,ownedOnly)
    }
    companion object {
        private val profiles=mutableMapOf<MarketScope,FusionSession>()
        var active:FusionSession?=null
            private set
        val catalog by lazy {
            CompletableFuture.supplyAsync {
                requireNotNull(FusionSession::class.java.getResourceAsStream("/fusion-data.json")).bufferedReader().use(FusionBook::read)
            }
        }
        private val page=Regex("""(\d+)(?:/| of )(\d+)""")
        private val owned=Regex("""Owned: ([\d,]+) Shards?""")
        private val footer=Regex("""[A-Z]+ [A-Z ]+ SHARD \(ID [A-Z]\d+\)""")
        private var previous:Any?=null
        private var state=-1
        private var lastRead=0L
        fun readSlots(book:FusionBook,slots:List<MenuSlot>):List<Triple<Shard,Long,Int>> {
            return slots.groupBy { it.index }.values.mapNotNull { it.singleOrNull() }.mapNotNull { slot->
                if(slot.index !in 9..44 || slot.index%9 in setOf(0,8))return@mapNotNull null
                val name=SafariRules.strip(slot.name).trim().removeSuffix(" Shard")
                val shard=book.items.find { it.name==name } ?: return@mapNotNull null
                val lore=slot.lore.map { SafariRules.strip(it).trim() }
                if(slot.itemId!=shard.id && !(slot.itemId=="ATTRIBUTE_SHARD" && SafariRules.strip(slot.name).trim()==name+" Shard") && !(slot.itemId in setOf("","ATTRIBUTE_SHARD") && lore.any(footer::matches)))return@mapNotNull null
                val n=lore.mapNotNull { owned.matchEntire(it)?.groupValues?.get(1)?.replace(",","")?.toLongOrNull() }.singleOrNull()
                    ?.takeIf { it in 0..Int.MAX_VALUE.toLong() } ?: return@mapNotNull null
                Triple(shard,n,slot.index)
            }
        }
        fun storage(root:java.nio.file.Path,scope:MarketScope):SavedHuntingBoxStore {
            val key=requireNotNull(SaleProfileEvidence.scope(scope.accountId,scope.profileId))
            return SavedHuntingBoxStore(root.resolve("fusion-stock/${key.accountId}-${key.profileId}.txt"))
        }
        fun transaction(scope:MarketScope?,text:String,now:Long) {
            if(scope==null || !FusionTransactions.relevant(text))return
            val session=profiles.getOrPut(scope,::FusionSession)
            if(session.pending.size<512)session.pending.addLast(text to now)
        }

        fun observe(scope:MarketScope?,screen:AbstractContainerScreen<*>?,slots:List<MenuSlot>,now:Long,worker:java.util.concurrent.Executor) {
            val old=active
            active=scope?.let {profiles.getOrPut(it,::FusionSession)}
            if(old!==active){previous=null;old?.transactions?.clear()}
            val session=active ?: return
            if(session.store==null) {
                val file=storage(ConfigStorage.directory,requireNotNull(scope))
                session.store=file
                session.initial=CompletableFuture.supplyAsync(file::read,worker)
            }
            session.initial?.let { pending->
                val raw=pending.getNow(null) ?: return
                if(raw.isNotEmpty()) {
                    if(catalog.isCompletedExceptionally)return
                    session.restore(raw,catalog.getNow(null) ?: return)
                }
                session.initial=null
            }
            if(session.pending.isNotEmpty()) {
                if(catalog.isCompletedExceptionally)return
                val book=catalog.getNow(null) ?: return
                var changed=false
                while(session.pending.isNotEmpty()) {
                    val (line,at)=session.pending.removeFirst()
                    if(session.receive(book,line,at))changed=true
                }
                if(changed)session.save(worker)
            }
            if(screen==null || !HuntingBoxShardParsing.isBox(screen.title.string)) {previous=null;return}
            if(previous===screen.menu && state==screen.menu.stateId && now-lastRead<750)return
            val book=if(catalog.isCompletedExceptionally)null else catalog.getNow(null)
            if(book==null)return
            previous=screen.menu;state=screen.menu.stateId;lastRead=now
            val found=readSlots(book,slots)
            if(found.isEmpty() || found.distinctBy {it.first}.size!=found.size)return
            var dirty=false
            for((s,n,i) in found) {
                if(session.record(s,n))dirty=true
                session.icons[s]=screen.menu.getSlot(i).item.copy()
            }
            page.find(screen.title.string)?.destructured?.let { (a,b)->
                val total=b.toIntOrNull() ?: return@let
                if(session.totalPages!=total)session.pages.clear()
                session.totalPages=total
                a.toIntOrNull()?.let { session.pages.add(it) }
            }
            if(dirty)session.save(worker)
            session.lastScan=now
        }
    }
}
