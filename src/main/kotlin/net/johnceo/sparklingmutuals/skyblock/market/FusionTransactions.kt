package net.johnceo.sparklingmutuals.skyblock.market

/** Available stock includes purchased inventory. Redeem already-counted items once when deposited. */
internal class FusionTransactions {
    private data class Selection(val a:String,val b:String,val out:String,val at:Long)
    private val clicks=ArrayDeque<Selection>()
    fun clear()=clicks.clear()
    fun select(a:String,b:String,out:String,now:Long) {
        if(clicks.size>=32)clicks.removeFirst()
        clicks.addLast(Selection(a,b,out,now))
    }

    fun parse(book:FusionBook,line:String,now:Long):Map<Shard,Long> {
        fun lookup(name:String)=book.items.singleOrNull { it.name.equals(name,true) }
        if(line.startsWith("[Bazaar] ")) {
            for((pattern,sign) in trades) {
                val match=pattern.matchEntire(line.removePrefix("[Bazaar] ")) ?: continue
                val (qty,name)=match.destructured
                val n=qty.replace(",","").toIntOrNull()?.takeIf { it>0 } ?: break
                val shard=lookup(name) ?: break
                return mapOf(shard to n.toLong()*sign)
            }
            return emptyMap()
        }
        val m=fusion.matchEntire(line) ?: return emptyMap()
        val out=lookup(m.groupValues[1]) ?: return emptyMap()
        val amount=m.groupValues[2].ifEmpty { "1" }.toIntOrNull()?.takeIf { it>0 } ?: return emptyMap()
        val changes=mutableMapOf(out to amount.toLong())
        val click=clicks.lastOrNull { now-it.at in 0..5000 && it.out.equals(out.name,true) } ?: return changes
        clicks.remove(click)
        val first=lookup(click.a) ?: return changes
        val second=lookup(click.b) ?: return changes
        // A bonus yield still consumes just one set of ingredients.
        for(s in listOf(first,second))changes[s]=changes.getOrDefault(s,0L)-s.count
        return changes
    }

    fun deposit(book:FusionBook,line:String):Pair<Shard,Long>? {
        val (qty,name,plural)=sent.matchEntire(line)?.destructured ?: return null
        val n=if(qty=="a" || qty=="an")1 else qty.replace(",","").toIntOrNull() ?: return null
        if(n<=0 || (n==1)!=plural.isEmpty())return null
        val shard=book.items.singleOrNull { it.name.equals(name,true) } ?: return null
        return shard to n.toLong()
    }

    companion object {
        private val sent=Regex("""You sent (a|an|[0-9]+(?:,[0-9]{3})*) (.+?) Shard(s?) to your Hunting Box[.]""")
        fun relevant(line:String)=sent.matches(line) || line.startsWith("FUSION! You obtained ") ||
            line.startsWith("[Bazaar] ") && line.contains(" Shard")
        private const val item="""([\d,]+)x (.+?) Shards?"""
        private const val price="""[\d,.]+ coins?"""
        private val trades=listOf(
            Regex("Bought $item for $price!") to 1,
            Regex("Sold $item for $price!") to -1,
            Regex("""Sell Offer Setup! $item for $price\.""") to -1,
            Regex("Cancelled! Refunded $item from cancelling Sell Offer!") to 1,
            Regex("""Claimed $item worth $price bought for [\d,.]+ each!""") to 1
        )
        private val fusion=Regex("""FUSION! You obtained (?:an? )?(.+?) Shard(?: x(\d+))?!(?: NEW!)?""")
    }
}
