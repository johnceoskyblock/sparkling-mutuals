package net.johnceo.sparklingmutuals.contest

import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** A confirmed menu baseline plus locally observed qualifying-score contests, scoped by account/profile. */
internal class TicketRewardLedger {
 private data class Entry(val state:TicketRewardCapacity=TicketRewardCapacity(), var pending:Long=-1, var clearOwed:Boolean=false)
 private val entries=linkedMapOf<String,Entry>()
 private var temporary=Entry()
 private var selected:String?=null
 private fun current()=selected?.let{entries.getValue(it)} ?: temporary
 fun select(scope:String?,promoteTemporary:Boolean=false) {
  if(scope==selected)return
  val old=temporary
  selected=scope
  temporary=Entry()
  if(scope!=null){
   if(promoteTemporary && old.state.count!=null){
    val prior=entries[scope]
    if(prior?.clearOwed==true)old.clearOwed=true
    prior?.state?.lastContest?.takeIf { it>old.state.lastContest }?.let { old.state.finishContest(it,0) }
    if(old.pending<=old.state.lastContest)old.pending=-1
    entries[scope]=old
   } else {
    val target=entries.getOrPut(scope){Entry()}
    if(promoteTemporary && old.pending>target.state.lastContest && old.pending>target.pending){
     if(target.pending>=0){target.state.finishContest(target.pending,50);if(target.state.count==28)target.clearOwed=true}
     target.pending=old.pending
    }
   }
   while(entries.size>8) {
    val remove=entries.keys.firstOrNull { it!=scope } ?: break
    entries.remove(remove)
   }
  }
 }
 fun disconnect(){selected=null;temporary=Entry()}
 fun needsIdentity()=entries.isNotEmpty() || temporary.state.count!=null
 fun clearOwed()=current().clearOwed
 fun markClearSent(){current().clearOwed=false}
 fun count()=current().state.count
 fun level()=current().state.level
 fun observeMenu(count:Int,window:Long,ended:Boolean):TicketRewardCapacity.Level? {
  if(count !in 0..28)return null
  val item=current()
  if(count>=28)item.clearOwed=true
  if(item.pending>=0 && (item.pending<window || item.pending==window && ended)) {
   item.state.finishContest(item.pending,0);item.pending=-1
  }
  if(ended && window>=0)item.state.finishContest(window,0)
  return item.state.observe(count)
 }
 fun observeScore(window:Long,score:Int) {
  val item=current()
  if(window>=0 && score>=50 && window>item.state.lastContest && window>item.pending)item.pending=window
 }
 fun finish(window:Long):TicketRewardCapacity.Level? {
  val item=current();if(item.pending<0 || item.pending>window || item.state.count==null)return null
  val observed=item.pending;item.pending=-1
  val notice=item.state.finishContest(observed,50)
  if(item.state.count==28)item.clearOwed=true
  return notice
 }
 fun advance(window:Long,ended:Boolean):TicketRewardCapacity.Level? {
  val pending=current().pending
  return if(pending>=0 && (pending<window || pending==window && ended)) finish(window) else null
 }
 fun export():String=JsonObject().apply {
  addProperty("version",1)
  add("profiles",JsonObject().apply {entries.forEach{(scope,item)->
   item.state.count?.let{count->add(scope,JsonObject().apply{addProperty("count",count);addProperty("last",item.state.lastContest);addProperty("pending",item.pending);addProperty("clearOwed",item.clearOwed)})}
  }})
 }.toString()
 fun restore(raw:String) {
  if(raw.length>65536)return
  val loaded=runCatching {
   val root=JsonParser.parseString(raw).asJsonObject;require(root.get("version").asInt==1)
   val profiles=root.getAsJsonObject("profiles");require(profiles.size()<=8)
   profiles.entrySet().associate{(key,value)->
    require(key.length in 1..96);val obj=value.asJsonObject
    val count=obj.get("count").asInt;val last=obj.get("last").asLong;val pending=obj.get("pending").asLong
    require(count in 0..28 && last>=-1 && pending>=-1 && (pending<0 || pending>last))
    val owed=obj.get("clearOwed")?.asBoolean ?: (count>=28)
    key to Entry(TicketRewardCapacity().apply{restore(count,last)},pending,owed)
   }
  }.getOrNull() ?: return
  loaded.forEach{(key,item)->if(key !in entries)entries[key]=item}
 }
}

/** An unchanged open item is not a fresh server observation every tick. */
internal class RewardSummaryObservation {
 private var screen:Any?=null
 private var value:Int?=null
 fun reset(){screen=null;value=null}
 fun observe(current:Any?,count:Int?):Int? {
  if(screen!==current){screen=current;value=null}
  if(count==null){value=null;return null}
  if(value==count)return null
  value=count;return count
 }
}

/** Only the server NPC result near the contest boundary is a completion signal. */
internal object RewardResultMessage {
 private val pattern=Regex("^\\[NPC] Miria: You earned a total of ([0-9][0-9,]*) points!$")
 fun score(text:String):Int? = pattern.matchEntire(net.johnceo.sparklingmutuals.safari.SafariRules.strip(text).trim())
  ?.groupValues?.get(1)?.replace(",","")?.toIntOrNull()
 fun window(time:java.time.LocalDateTime):Long? {
  val elapsed=Math.floorMod(time.toLocalTime().toSecondOfDay()-15*60,1200)
  val current=ContestTracker.absoluteWindow(time)
  return when {elapsed>=1170->current;elapsed<30->current-1;else->null}
 }
}
