package net.johnceo.sparklingmutuals.skyblock.market

import net.johnceo.sparklingmutuals.safari.SafariRules

/** Read-only guidance for the two different grids. No input, output or navigation clicks. */
internal object FusionHighlight {
    enum class Step { START, PARTNER, RESULT }
    private val titlePattern=Regex("""(?:\(\d+/\d+\) )?(Fusion Box|Shard Fusion)(?: \(Page \d+(?:/| of )\d+\))?""")
    private fun clean(text:String)=SafariRules.strip(text).trim()
    fun step(title:String,index:Int):Step? {
        if(index%9 !in 1..7 || index !in 10..43)return null
        return when(titlePattern.matchEntire(clean(title))?.groupValues?.get(1)) {
            "Fusion Box"->Step.START
            "Shard Fusion"->when(index) { in 28..43->Step.PARTNER; in 14..16->Step.RESULT; else->null }
            else->null
        }
    }
    fun matches(route:Fusion,step:Step,first:String,label:String,lore:List<String>,second:String=""):Boolean {
        val paired=clean(second).removeSuffix(" Shard")==route.b.name
        if(step==Step.RESULT)return paired && clean(first).removeSuffix(" Shard")==route.a.name &&
            clean(label).removeSuffix(" Shard")==route.out.name && lore.any { clean(it)=="Click to fuse!" }
        if(step==Step.PARTNER && paired)return false
        val starting=step==Step.START
        val s=if(starting)route.a else route.b
        if(clean(label).removeSuffix(" Shard")!=s.name)return false
        if(!starting && clean(first).removeSuffix(" Shard")!=route.a.name)return false
        val action=if(starting)"Click to fuse ${s.count}!" else "Click to select!"
        return lore.any { clean(it)=="Required to fuse: ${s.count}" } && lore.any { clean(it)==action }
    }
}
