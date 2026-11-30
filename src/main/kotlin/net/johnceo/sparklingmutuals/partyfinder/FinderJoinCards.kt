package net.johnceo.sparklingmutuals.partyfinder

/** Confirmed roster differences only; disabled cards do not accumulate a backlog. */
internal class FinderJoinCards {
 private var previous:Set<String>?=null
 fun start(members:Set<String>){previous=members.toSet()}
 fun reset(){previous=null}
 fun observe(members:Set<String>,enabled:Boolean):Set<String>{
  val old=previous;previous=members.toSet()
  return if(enabled&&old!=null) members-old else emptySet()
 }
}
