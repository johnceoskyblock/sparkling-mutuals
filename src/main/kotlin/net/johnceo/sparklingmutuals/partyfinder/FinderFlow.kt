package net.johnceo.sparklingmutuals.partyfinder

import net.johnceo.sparklingmutuals.safari.SafariMode

enum class FinderMode(val key:String,val label:String,val mode:SafariMode) {
 UNIQUE("unique","Unique",SafariMode.UNIQUE), FULL_CLEAR("full_clear","Full Clear",SafariMode.FULL_CLEAR),
 SPARKLING("sparkling","Sparkle Checks",SafariMode.SPARKLING), WARP_DOOM("warp_doom","Sparkle Warp: Doomspiral",SafariMode.SPARKLING), WARP_WUMPA("warp_wumpa","Sparkle Warp: Wumpa",SafariMode.SPARKLING);
 companion object {fun from(key:String)=entries.firstOrNull{it.key==key}}
}
data class FinderRequest(val id:String,val host:String,val guest:String,val name:String,val expires:Long,val status:String,val mode:String,val hotspot:Boolean,val hostName:String)
data class FinderParty(val id:String,val name:String,val mode:String,val hotspot:Boolean,val members:List<String>,val revision:String,val requirements:FinderRequirements=FinderRequirements())
data class FinderChoice(val mode:SafariMode,val hotspot:Boolean,val label:String)
/** A request is consent only for its advertised host, for its bounded lifetime. */
class FinderFlow {
 var pending:FinderRequest?=null;private set
 private var accepted=false
 private var confirming=false
 val waitingForJoin get()=accepted||confirming
 fun matchesRequest(expected:FinderRequest)=pending?.let { it.id==expected.id && it.host==expected.host && it.guest==expected.guest && it.hostName.equals(expected.hostName,true) && it.mode==expected.mode && it.hotspot==expected.hotspot && it.expires==expected.expires } == true
 fun notSent(){accepted=false}
 fun request(r:FinderRequest){if(pending?.id!=r.id){accepted=false;confirming=false};pending=r}
 fun reset(){pending=null;accepted=false;confirming=false}
 fun joinNotice(host:String,now:Long):Boolean {val r=pending ?: return false;if(r.expires<=now||!host.equals(r.hostName,true))return false;confirming=true;return true}
 fun acceptInvite(host:String,now:Long,alreadyInParty:Boolean):Boolean {
  val r=pending ?: return false
  if(alreadyInParty||accepted||confirming||r.expires<=now||!host.equals(r.hostName,true)||r.status !in setOf("pending","invited"))return false
  accepted=true;return true
 }
 fun joined(host:String,now:Long):FinderChoice? {
  val r=pending ?: return null
  if(r.expires<=now||!host.equals(r.hostName,true))return null
  val mode=FinderMode.from(r.mode) ?: return null
  reset();return FinderChoice(mode.mode,r.hotspot,mode.label)
 }
 companion object {
  private val invite=Regex("^(?:\\[[^]\\r\\n]+] )*([A-Za-z0-9_]{1,16}) has invited you to join their party!$")
  private val joined=Regex("^You have joined (?:\\[[^]\\r\\n]+] )*([A-Za-z0-9_]{1,16})'s? party!$")
  fun inviter(text:String)=net.johnceo.sparklingmutuals.safari.SafariMessages.lines(text).firstNotNullOfOrNull{invite.matchEntire(it.trim())?.groupValues?.get(1)}
  fun hasInviteSeat(members:Set<String>,invitedGuests:Set<String>)=members.size+(invitedGuests-members).size<4
  fun expectedLeader(expected:String,actual:String?)=expected.matches(Regex("[0-9a-f]{32}"))&&actual?.replace("-","")?.equals(expected,true)==true
  fun joinedHost(text:String)=joined.matchEntire(text.replace(Regex("§."),"").trim())?.groupValues?.get(1)
 }
}
