package net.johnceo.sparklingmutuals.skyblock.market

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class FusionModelTest {
    private val a=Shard("a","a",2,true)
    private val b=Shard("b","b",5,true)
    private val c=Shard("c","c",5,false)
    private val r=Fusion(a,b,c,2)
    private val book=FusionBook(listOf(a,b,c),listOf(r))
    private val m=FusionMarket(mapOf(a to 6L,b to 6L),emptySet(),mapOf(a to 2.0,b to 1.0,c to 20.0),
        mapOf(a to 3.0,b to 2.0),8.0,false)
    @Test fun budgetAndSharedStock() {
        assertEquals(2L,m.capacity(emptyMap(),r))
        assertEquals(1L,m.copy(budget=7.99).capacity(emptyMap(),r))
        val v=m.price(mapOf(r to 1L,r.reverse() to 1L))!!
        assertEquals(4L,v.missing[b])
        assertEquals(8.0,v.spend)
        assertEquals(58.0,v.gain)
        assertNull(m.price(mapOf(r.reverse() to 2L)))
        assertEquals(1L,m.copy(ownedOnly=true).capacity(emptyMap(),r))
        assertEquals(3L,m.copy(buys=mapOf(b to 0.5)).capacity(emptyMap(),r))
    }
    @Test fun selfFusion() {
        val same=r.copy(b=a)
        assertEquals(2L,m.capacity(emptyMap(),same))
        assertEquals(2L,m.price(mapOf(same to 2L))!!.missing[a])
        assertEquals(1L,m.copy(ownedOnly=true).capacity(emptyMap(),same))
    }
    @Test fun constraints() {
        assertTrue(m.copy(stock=emptyMap()).solve(book){false}.first.isEmpty())
        assertTrue(m.copy(hidden=setOf(b)).solve(book){false}.first.isEmpty())
        assertTrue(m.copy(sells=emptyMap()).solve(book){false}.first.isEmpty())
        val (plan,optimal)=m.solve(book){false}
        assertTrue(optimal)
        assertEquals(58.0,m.price(plan)!!.gain)
    }
    @Test fun slots() {
        val slot=MenuSlot(10,"ATTRIBUTE_SHARD","c Shard",listOf("Owned: 1,234 Shards"))
        assertEquals(1234L,FusionSession.readSlots(book,listOf(slot)).single().second)
        assertTrue(FusionSession.readSlots(book,listOf(slot,slot)).isEmpty())
        assertTrue(FusionSession.readSlots(book,listOf(slot.copy(index=45))).isEmpty())
        assertTrue(FusionSession.readSlots(book,listOf(slot.copy(itemId="STONE"))).isEmpty())
        assertEquals(0L,FusionSession.readSlots(book,listOf(slot.copy(lore=listOf("Owned: 0 Shards")))).single().second)
    }
    @Test fun catalog() {
        val data=FusionSession.catalog.join()
        for(s in data.items)assertNotNull(javaClass.getResource("/assets/sparkling-mutuals/textures/fusion/${s.id.lowercase()}.png"),s.id)
        assertEquals(37,data.byInput.size)
        assertEquals(29266,data.routes.size)
        assertEquals(266,data.routes.map { it.out }.distinct().size)
        val names=data.byInput.keys.map { it.name }
        assertTrue("Scrappy" in names)
        assertFalse(data.routes.any { it.out.name=="Stoneworm" && setOf(it.a.name,it.b.name)==setOf("Chuckwalla","Solar") })
        val all=data.items.associateWith { 30L }
        val prices=data.items.associateWith { if(it.safari)1.0 else 100.0 }
        val market=FusionMarket(all,emptySet(),prices,prices,10000.0,false)
        val (plan,exact)=market.solve(data){false}
        assertFalse(exact)
        assertTrue(market.price(plan)!!.gain>0)
    }
    @Test fun sortedProfitKeepsSharedCosts() {
        val plan=linkedMapOf(r.copy(yieldCount=1) to 1L,r to 1L)
        val rows=m.breakdown(plan)
        assertEquals(r,rows.first().route)
        assertEquals(8.0,rows.first().shopping)
        assertEquals(m.price(plan)!!.gain,rows.sumOf { it.profit!! })
    }
    @Test fun selectPartnerAndReserveOtherRoutes() {
        val d=Shard("d","d",2,false)
        val alt=r.copy(b=d)
        val options=FusionBook(book.items+d,listOf(r,alt))
        val market=m.copy(buys=m.buys+(d to 1.0))
        val fixed=r.copy(yieldCount=1)
        val picked=market.bestPartner(options,mapOf(fixed to 1L,r to 1L),r)!!
        assertEquals(alt,picked.route)
        assertEquals(2L,picked.batches)
        assertEquals(4L,picked.additions[d])
        assertEquals(1L,picked.plan[fixed])
        assertFalse(r in picked.plan)
        assertEquals(r,market.copy(hidden=setOf(d)).bestPartner(options,emptyMap(),r)!!.route)
        assertEquals(1L,market.copy(ownedOnly=true).bestPartner(options,emptyMap(),r)!!.batches)
    }
    @Test fun previewLossWithoutPlanningIt() {
        val cheap=m.copy(sells=m.sells+(c to 1.0))
        assertEquals(-7.0,cheap.bestPartner(book,emptyMap(),r)!!.gain)
        assertTrue(cheap.solve(book){false}.first.isEmpty())
        assertEquals(4L,m.ingredients(r.copy(b=a),1).single().need)
        assertEquals(8.0,m.ingredients(r,2).last().cost)
        assertTrue(m.blocker(r,mapOf(r.copy(out=b) to 2L))!!.contains("budget"))
        assertTrue(m.copy(hidden=setOf(b)).blocker(r,emptyMap())!!.contains("Hidden"))
        assertTrue(m.copy(sells=m.sells-c).blocker(r,emptyMap())!!.contains("sell price"))
        assertTrue(m.copy(stock=mapOf(a to 2L),ownedOnly=true).blocker(r,emptyMap())!!.contains("Owned only"))
        assertTrue(m.copy(stock=mapOf(a to 2L),buys=emptyMap()).blocker(r,emptyMap())!!.contains("buy price"))
        assertTrue(m.copy(stock=mapOf(a to 2L)).blocker(r,mapOf(r.copy(b=a) to 1L))!!.contains("reserved"))
    }
    @Test fun persistentStock(@org.junit.jupiter.api.io.TempDir root:java.nio.file.Path) {
        val scope=MarketScope("1".repeat(32),"2".repeat(32))
        val file=FusionSession.storage(root,scope)
        val before=FusionSession()
        before.record(a,1234);before.record(c,8)
        assertTrue(file.write(before.snapshot()))
        val after=FusionSession()
        after.restore(file.read()+"\nb=-1\nother=5",book)
        assertEquals(before.counts,after.counts)
        assertEquals(2,after.cachedCount)
        after.record(a,0)
        assertEquals(1,after.cachedCount)
        assertTrue(file.write(after.snapshot()))
        val next=FusionSession()
        next.restore(file.read(),book)
        assertEquals(mapOf(a to 0L,c to 8L),next.counts)
        assertEquals("",FusionSession.storage(root,scope.copy(accountId="3".repeat(32))).read())
        assertEquals("",FusionSession.storage(root,scope.copy(profileId="3".repeat(32))).read())
    }
    @Test fun confirmedTransactions() {
        val t=FusionTransactions()
        val session=FusionSession()
        fun apply(line:String,at:Long=100L)=session.applyChanges(t.parse(book,line,at))
        assertTrue(apply("[Bazaar] Bought 1,234x a Shard for 2,500.5 coins!"))
        assertFalse(apply("You sent 64 a Shards to your Hunting Box."))
        assertFalse(apply("[Bazaar] Buy Order Setup! 10x a Shard for 10 coins."))
        assertTrue(apply("[Bazaar] Claimed 10x b Shard worth 100 coins bought for 10 each!"))
        assertTrue(apply("[Bazaar] Sold 4x a Shard for 20 coins!"))
        assertTrue(apply("[Bazaar] Sell Offer Setup! 50x a Shard for 50 coins."))
        assertFalse(apply("[Bazaar] Claimed 10 coins from selling 1x a Shard at 10 each!"))
        assertTrue(apply("[Bazaar] Cancelled! Refunded 40x a Shard from cancelling Sell Offer!"))
        assertFalse(apply("Party > User: [Bazaar] Sold 20x a Shard for 20 coins!"))
        assertEquals(1220L,session.counts[a])
        t.select("a","b","c",99)
        assertTrue(apply("FUSION! You obtained c Shard x2! NEW!"))
        assertEquals(mapOf(a to 1218L,b to 5L,c to 2L),session.counts)
        t.select("a","a","c",99)
        assertTrue(apply("FUSION! You obtained a c Shard!"))
        assertEquals(1214L,session.counts[a])
        t.select("a","b","c",100)
        assertEquals(mapOf(c to 1L),t.parse(book,"FUSION! You obtained an c Shard!",6000))
    }
    @Test fun boxDeposits() {
        val fish=c.copy(name="Cavernfish")
        val catalog=FusionBook(listOf(fish),emptyList())
        val initial=FusionSession()
        val sent="You sent 64 Cavernfish Shards to your Hunting Box."
        assertTrue(FusionTransactions.relevant(sent))
        assertTrue(initial.receive(catalog,sent,0))
        assertEquals(64L,initial.counts[fish])
        initial.receive(catalog,"[Bazaar] Bought 80x Cavernfish Shard for 100 coins!",1)
        assertTrue(initial.receive(catalog,sent,2))
        assertEquals(144L,initial.counts[fish])
        val next=FusionSession()
        next.restore(initial.snapshot(),catalog)
        next.receive(catalog,sent,3)
        assertEquals(192L,next.counts[fish])
        next.receive(catalog,"You sent a Cavernfish Shard to your Hunting Box.",4)
        assertEquals(193L,next.counts[fish])
        assertFalse(next.receive(catalog,"Party > User: $sent",5))
        next.receive(catalog,"FUSION! You obtained Cavernfish Shard x2!",6)
        next.receive(catalog,"You sent 2 Cavernfish Shards to your Hunting Box.",7)
        assertEquals(195L,next.counts[fish])
        next.record(fish,30)
        next.receive(catalog,sent,8)
        assertEquals(94L,next.counts[fish])
    }
    @Test fun fusionGrid() {
        val start=FusionHighlight.Step.START
        val partner=FusionHighlight.Step.PARTNER
        assertEquals(start,FusionHighlight.step("(1/3) Fusion Box",42))
        assertEquals(partner,FusionHighlight.step("Shard Fusion",33))
        for(i in listOf(10,11,12,13,17,27,35,36,44,49,54))assertNull(FusionHighlight.step("Shard Fusion",i))
        assertNull(FusionHighlight.step("Hunting Box",33))
        val route=r.reverse().copy(a=b.copy(name="Polaris"),b=a.copy(name="Treefrog"))
        assertTrue(FusionHighlight.matches(route,start,"","§aPolaris",listOf("Required to fuse: 5","Click to fuse 5!")))
        val result=FusionHighlight.Step.RESULT
        for(i in 14..16)assertEquals(result,FusionHighlight.step("Shard Fusion",i))
        val output=listOf("Click to fuse!")
        assertTrue(FusionHighlight.matches(route,result,"Polaris","c",output,"Treefrog"))
        assertFalse(FusionHighlight.matches(route,result,"Polaris","c",output,"Other"))
        assertFalse(FusionHighlight.matches(route,result,"Polaris","Other",output,"Treefrog"))
        val lore=listOf("Required to fuse: 2","§eClick to select!")
        assertTrue(FusionHighlight.matches(route,partner,"Polaris","Treefrog",lore))
        assertFalse(FusionHighlight.matches(route,partner,"Polaris","Treefrog",lore,"Treefrog"))
        assertFalse(FusionHighlight.matches(route,partner,"Other","Treefrog",lore))
        assertFalse(FusionHighlight.matches(route,partner,"Polaris","Treefrog",listOf("Click to confirm!")))
        assertFalse(FusionHighlight.matches(route,partner,"Polaris","Treefrog King",lore))
    }
}
