package net.johnceo.sparklingmutuals.skyblock.market

import com.google.gson.JsonParser
import java.io.Reader

internal data class Shard(val id:String,val name:String,val count:Int,val safari:Boolean)
internal data class Fusion(val a:Shard,val b:Shard,val out:Shard,val yieldCount:Int) {
    fun reverse()=copy(a=b,b=a)
    fun orientations()=listOf(this,reverse()).distinct().filter { it.a.safari }
}
internal class FusionBook(val items:List<Shard>,val routes:List<Fusion>) {
    val byInput=routes.flatMap { it.orientations() }.groupBy { it.a }
    companion object {
        fun read(reader:Reader):FusionBook {
            val root=JsonParser.parseReader(reader).asJsonObject
            val items=root["shards"].asJsonObject.entrySet().associate { (key,value) ->
                val obj=value.asJsonObject
                val id=obj["internal_id"].asString
                val name=obj["name"].asString
                require(name.length in 1..64 && name.none { it.isISOControl() })
                key to Shard(id,name,obj["fuse_amount"].asInt.also { require(it in 1..5) },name in SaleProducts.names.values)
            }
            require(items.values.count { it.safari }==37)
            val routes=linkedSetOf<Fusion>()
            for((out,groups) in root["recipes"].asJsonObject.entrySet()) {
                for((yield,rows) in groups.asJsonObject.entrySet()) {
                    for(pair in rows.asJsonArray) {
                        val ids=pair.asJsonArray.map { it.asString }.sorted()
                        val a=items.getValue(ids[0])
                        val b=items.getValue(ids[1])
                        if(a.safari || b.safari) routes.add(Fusion(a,b,items.getValue(out),yield.toInt().also { require(it in 1..2) }))
                    }
                }
            }
            return FusionBook(items.values.toList(),routes.toList())
        }
    }
}

internal data class FusionTotal(val revenue:Double,val forgone:Double,val spend:Double,
                               val missing:Map<Shard,Long>,val used:Map<Shard,Long>) {
    val gain get()=revenue-forgone-spend
}
internal data class FusionMarket(val stock:Map<Shard,Long>,val hidden:Set<Shard>,val sells:Map<Shard,Double>,
                                val buys:Map<Shard,Double>,val budget:Double,val ownedOnly:Boolean) {
    fun have(s:Shard)=stock[s] ?: 0L
    // Each oriented batch reserves a full Safari side. Other inputs share the remaining stock.
    fun price(plan:Map<Fusion,Long>, enforce:Boolean=true):FusionTotal? {
        val needs=mutableMapOf<Shard,Long>()
        val reserved=mutableMapOf<Shard,Long>()
        var revenue=0.0
        for((r,n) in plan) {
            if(n !in 1..Int.MAX_VALUE.toLong() || !r.a.safari || r.a in hidden || r.b in hidden)return null
            if(reserved.merge(r.a,n*r.a.count,Long::plus)!!>have(r.a) && enforce)return null
            needs.merge(r.a,n*r.a.count,Long::plus)
            needs.merge(r.b,n*r.b.count,Long::plus)
            revenue+=(sells[r.out] ?: return null)*n*r.yieldCount
        }
        val missing=mutableMapOf<Shard,Long>()
        var spend=0.0
        var forgone=0.0
        for((s,n) in needs) {
            val used=minOf(have(s),n)
            if(used>0)forgone+=(sells[s] ?: return null)*used
            if(n>used) {
                missing[s]=n-used
                spend+=(buys[s] ?: return null)*(n-used)
            }
        }
        if(enforce && (spend>budget || ownedOnly && missing.isNotEmpty()))return null
        return FusionTotal(revenue,forgone,spend,missing,needs.mapValues { minOf(it.value,have(it.key)) })
    }
    fun capacity(plan:Map<Fusion,Long>,r:Fusion):Long {
        var lo=0L
        var hi=have(r.a)/r.a.count
        while(lo<hi) {
            val mid=(lo+hi+1)/2
            if(price(plan+(r to (plan.getOrDefault(r,0L)+mid)))!=null)lo=mid else hi=mid-1
        }
        return lo
    }

    data class Line(val route:Fusion,val batches:Long,val profit:Double?,val shopping:Double?)

    // Attribute shared inventory in allocation order before sorting the view.
    fun breakdown(plan:Map<Fusion,Long>):List<Line> {
        val prefix=linkedMapOf<Fusion,Long>()
        var previous=price(prefix)
        return plan.map { (r,n)->
            prefix[r]=n
            val after=price(prefix)
            val before=previous
            previous=after
            if(after==null || before==null)Line(r,n,null,null)
            else Line(r,n,after.gain-before.gain,after.spend-before.spend)
        }.sortedByDescending { it.profit }
    }

    data class Choice(val route:Fusion,val batches:Long,val plan:Map<Fusion,Long>,
                      val gain:Double,val cost:Double,val additions:Map<Shard,Long>)

    fun bestPartner(book:FusionBook,plan:Map<Fusion,Long>,selected:Fusion, pinned:Fusion?=null):Choice? {
        val fixed=plan-selected
        val base=price(fixed) ?: return null
        var best:Choice?=null
        for(r in book.byInput[selected.a].orEmpty()) {
            if(r.out!=selected.out || pinned!=null && pinned!=r)continue
            val max=capacity(fixed,r)
            if(max==0L)continue
            // Profit is linear between the two stock exhaustion thresholds.
            val points=mutableSetOf(1L,max)
            for(s in setOf(r.a,r.b)) {
                val remaining=have(s)-base.used.getOrDefault(s,0L)
                val limit=remaining/(s.count*if(r.a==r.b)2 else 1)
                points.add(limit);points.add(limit+1)
            }
            for(n in points) {
                if(n !in 1..max)continue
                val updated=fixed+(r to (fixed.getOrDefault(r,0L)+n))
                val total=price(updated) ?: continue
                val gain=total.gain-base.gain
                val cost=total.spend-base.spend
                val prev=best
                if(prev!=null && (gain<prev.gain || gain==prev.gain && cost>=prev.cost))continue
                val extra=total.missing.mapValues { (s,q)->q-base.missing.getOrDefault(s,0L) }.filterValues { it>0 }
                best=Choice(r,n,updated,gain,cost,extra)
            }
        }
        return best
    }

    // Preview stays available even when a batch cannot be put in the plan.
    data class Ingredient(val shard:Shard,val need:Long,val owned:Long,val cost:Double?) {
        val missing get()=need-owned
    }
    fun ingredients(r:Fusion,n:Long,base:FusionTotal?=null)=listOf(r.a,r.b).groupingBy { it }.eachCount().map { (s,k)->
        val need=n*s.count*k
        val owned=minOf(need,have(s)-(base?.used?.get(s) ?: 0L))
        Ingredient(s,need,owned,if(owned==need)0.0 else buys[s]?.times(need-owned))
    }

    fun blocker(r:Fusion,fixed:Map<Fusion,Long>):String? {
        val base=price(fixed) ?: return "Existing plan invalid · review stock, prices and budget"
        val rows=ingredients(r,1,base)
        val reserved=fixed.entries.sumOf { (route,n)->if(route.a==r.a)n*r.a.count else 0L }
        return when {
            r.a in hidden -> "Hidden input · show ${r.a.name} in Inventory"
            r.b in hidden -> "Hidden partner · show ${r.b.name} in Inventory"
            have(r.a)<r.a.count -> "Need ${r.a.count-have(r.a)} more owned ${r.a.name} to start"
            have(r.a)-reserved<r.a.count -> "${r.a.name} reserved by other fusions"
            ownedOnly && rows.any { it.missing>0 } -> "Owned only · missing or reserved ${rows.first { it.missing>0 }.shard.name}"
            r.out !in sells -> "Missing or stale sell price · ${r.out.name}"
            else -> {
                for(row in rows) {
                    if(row.owned>0 && row.shard !in sells)return "Missing or stale sell price · ${row.shard.name}"
                    if(row.cost==null)return "Missing or stale buy price · ${row.shard.name}"
                }
                if(rows.sumOf { it.cost!! }+base.spend>budget)"Over remaining budget" else null
            }
        }
    }

    // Identical oriented inputs have identical constraints. Keep the highest net output.
    fun solve(book:FusionBook,stop:()->Boolean):Pair<Map<Fusion,Long>,Boolean> {
        val candidates=mutableMapOf<Pair<Shard,Shard>,Fusion>()
        fun revenue(r:Fusion)=(sells[r.out] ?: 0.0)*r.yieldCount
        for((a,rows) in book.byInput) {
            if(a in hidden || have(a)<a.count)continue
            for(r in rows) {
                if(stop())throw java.util.concurrent.CancellationException()
                if(r.b in hidden || r.out !in sells)continue
                val key=a to r.b
                if(revenue(r)>(candidates[key]?.let(::revenue) ?: 0.0))candidates[key]=r
            }
        }
        // An optimistic bound also retains routes whose bought units cost less than owned units.
        fun bound(r:Fusion)=revenue(r)-r.a.count*(sells[r.a] ?: Double.POSITIVE_INFINITY)-
            r.b.count*minOf(sells[r.b] ?: Double.POSITIVE_INFINITY,buys[r.b] ?: Double.POSITIVE_INFINITY)
        val rows=candidates.values.filter { bound(it)>0 && price(mapOf(it to 1L))!=null }
        var best=emptyMap<Fusion,Long>()
        var gain=0.0
        val deadline=System.nanoTime()+18_000_000_000L
        fun done()=stop() || System.nanoTime()>=deadline
        fun consider(plan:Map<Fusion,Long>,value:Double) {
            if(value>gain) { best=plan.toMap();gain=value }
        }
        // Seed a feasible result in several orders before bounded integer enumeration.
        for(order in listOf(rows.sortedByDescending(::bound),rows.sortedByDescending { bound(it)/it.a.count },
            rows.sortedByDescending { price(mapOf(it to 1L))!!.gain })) {
            val plan=mutableMapOf<Fusion,Long>()
            var value=0.0
            for(r in order) {
                if(done())break
                val max=capacity(plan,r)
                if(max==0L)continue
                val free=(have(r.b)-(price(plan)!!.used[r.b] ?: 0L))/(r.b.count+if(r.a==r.b)r.a.count else 0)
                val options=listOf(max,free.coerceAtMost(max),1L).filter { it>0 }
                val (n,total)=options.map { it to price(plan+(r to it))!!.gain }.maxBy { it.second }
                if(total>value) {plan[r]=n;value=total;consider(plan,value)}
            }
        }
        val current=mutableMapOf<Fusion,Long>()
        fun visit(i:Int):Boolean {
            if(done())return false
            if(i==rows.size) {consider(current,price(current)!!.gain);return true}
            val r=rows[i]
            for(n in capacity(current,r) downTo 0L) {
                if(n>0)current[r]=n else current.remove(r)
                if(!visit(i+1))return false
            }
            return true
        }
        val exact=rows.size<=48 && visit(0)
        check(price(best)?.gain==gain)
        return best to exact
    }
}
