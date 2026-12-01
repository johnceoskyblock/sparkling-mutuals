package net.johnceo.sparklingmutuals.contest

/** Only roster-verified reports can hold a party leader; membership changes discard departed players. */
internal class RewardPartyStatus {
 private val blocked=mutableSetOf<String>()
 fun observe(id:String,full:Boolean,roster:Set<String>) {
  blocked.retainAll(roster)
  if(id !in roster)return
  if(full)blocked.add(id) else blocked.remove(id)
 }
 fun full(roster:Set<String>):Set<String> { blocked.retainAll(roster);return blocked.toSet() }
 fun waiting(roster:Set<String>,self:String,localFull:Boolean?):Set<String> {
  val result=full(roster).toMutableSet()
  if(self in roster && localFull==true)result.add(self)
  if(localFull==false)result.remove(self)
  return result
 }
 fun clear(){blocked.clear()}
 companion object {
  const val FULL="[SM] Miria rewards full (28/28)"
  const val CLEAR="[SM] Miria rewards available"
  fun parse(body:String):Boolean? = when(body.trim()){FULL->true;CLEAR->false;else->null}
 }
}
