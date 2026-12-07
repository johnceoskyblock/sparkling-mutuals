package net.johnceo.sparklingmutuals.partyfinder

import net.johnceo.sparklingmutuals.compat.*
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents
import net.johnceo.sparklingmutuals.LocalChat
import net.johnceo.sparklingmutuals.alerts.AutomatedCommands
import net.johnceo.sparklingmutuals.commands.HotspotToggle
import net.johnceo.sparklingmutuals.party.PartyManager
import net.johnceo.sparklingmutuals.safari.completion.SafariFullClear
import net.johnceo.sparklingmutuals.safari.SafariRules
import net.minecraft.client.Minecraft

/** Shared by Standard and Full; consent is restricted to this active finder session. */
object PartyFinder {
 private val transport=FinderTransport()
 private val flow=FinderFlow()
 var parties:List<FinderParty> = emptyList();private set
 var status="Open the finder to connect.";private set
 var hosting=false;private set
 var busy=false;private set
 var hostMode=FinderMode.UNIQUE;private set
 var hostHotspot=false;private set
 var hostRequirements=FinderRequirements();private set
 private val joinCards=FinderJoinCards()
 private var finderLeader:String?=null
 private var cardRevision=-1L
 private var registered=false
 private var identity=""
 private var connection:Any?=null
 private var epoch=0L
 private var nextPoll=0L
 private var lastPoll=0L
 private var pollFailures=0
 private var socketWasFresh=false
 private var nextPublish=0L
 private var seenInvite:String?=null
 private var requests:List<FinderRequest> = emptyList()
 private val invited=hashMapOf<String,Long>()
 var requirementsSupported=false;private set
 private var stateVersion=0L
 private var rosterRevision=-1L
 private val sending=hashSetOf<String>()
 val pending get()=flow.pending
 val active get()=hosting||flow.pending!=null||(Minecraft.getInstance().smScreen is PartyFinderScreen||Minecraft.getInstance().smScreen is PartyFinderCreateScreen)
 fun register(){if(registered)return;registered=true;transport.onState=::receive
  ClientReceiveMessageEvents.GAME.register { message,overlay -> if(!overlay)Minecraft.getInstance().execute { chat(message.string) } }
 }
 private fun tell(text:String){Minecraft.getInstance().player?.sendSystemMessage(LocalChat.component("[SM] $text"))}
 private fun call(path:String,body:JsonObject?=null,done:(JsonObject)->Unit={}) {
  if(!validServer(Minecraft.getInstance())){status="Join Hypixel to use Party Finder.";return}
  if(busy)return;busy=true;val requestedEpoch=epoch
  val completion:(Result<JsonObject>)->Unit=completed@{result->busy=false;if(epoch!=requestedEpoch)return@completed;result.onSuccess{it.get("stateVersion")?.asLong?.let{v->stateVersion=maxOf(stateVersion,v)};status="Connected";done(it)}.onFailure{
   if(path=="/state"){
    val serverDelay=(it as? FinderTransport.HttpFailure)?.retryAfterMillis ?: 0L
    nextPoll=System.currentTimeMillis()+maxOf(retryDelayMillis(pollFailures++,5000),serverDelay.coerceAtMost(Long.MAX_VALUE/2))
   }
   status=when(it.message){"finder_not_deployed"->"Party finder backend is not enabled yet.";"rate_limited"->"Slow down; retry shortly."
    "profile_key_unavailable","profile_key_expired"->"Minecraft signing key unavailable. Reconnect and retry."
    "profile_lookup_unavailable","stale_profile"->"Fresh Minecraft profile unavailable. Retry shortly."
    "profile_proof_unsupported"->"Finder server needs the profile-proof update."
    "invalid_profile_proof","session_unverified"->"Minecraft ownership verification failed; no party listed."
    else->"Party finder: ${it.message?.take(90) ?: "Connection failed"}"}
  }}
  if(path=="/join" && body!=null)transport.requestJoin(body.get("host").asString,completion) else transport.request(path,body,completion)
 }
 fun refresh(){
  if(pollFailures>0 && System.currentTimeMillis()<nextPoll)return
  call("/state"){ if(receive(it))pollFailures=0 }
 }
 private fun self()=Minecraft.getInstance().player?.uuid?.toString()?.replace("-","")
 private fun validServer(client:Minecraft)=client.currentServer?.ip?.substringBefore(':')?.lowercase()?.let{it=="hypixel.net"||it.endsWith(".hypixel.net")}==true
 fun publish(mode:FinderMode,hotspot:Boolean,background:Boolean=false,requirements:FinderRequirements=FinderRequirements(),onPublished:()->Unit={}){
  val client=Minecraft.getInstance();if(!validServer(client))return tell("Join Hypixel first.")
  if(busy)return
  if(!requirementsSupported && requirements.labels().isNotEmpty())return tell("This Finder server does not support listing requirements.")
  val expectedEpoch=epoch
  PartyManager.refreshPartyInfo(quietWhenSolo=background) {
   if(epoch!=expectedEpoch)return@refreshPartyInfo
   self() ?: return@refreshPartyInfo
   if(PartyManager.hasTeammates(client)&&PartyManager.isLeader(client.player!!.uuid.toString())!=true)return@refreshPartyInfo tell("Only the party leader can list a party.")
   val members=PartyManager.withLocal(client.player!!.uuid.toString())?.map{it.replace("-","")} ?: return@refreshPartyInfo tell("Party roster is not confirmed yet.")
   val body=JsonObject().apply{addProperty("mode",mode.key);addProperty("hotspot",hotspot);add("members",JsonArray().apply{members.forEach(::add)});requirements.writeTo(this)}
   call("/publish",body){
    val changed=!hosting||hostMode!=mode||hostHotspot!=hotspot
    hosting=true;hostMode=mode;hostHotspot=hotspot;hostRequirements=requirements;
    self()?.let{if(finderLeader!=it)startCards(it,client)}
    if(changed){SafariFullClear.select(mode.mode);HotspotToggle.set(hotspot,feedback={client.player?.sendSystemMessage(it)})}
    nextPublish=System.currentTimeMillis()+30000;status="Party listed · automatic invitations active";refreshLater();onPublished()}
  }
 }
 private fun refreshLater(){if(pollFailures==0 && !transport.socketFresh())nextPoll=0}
 fun join(party:FinderParty){
  val client=Minecraft.getInstance();if(!validServer(client))return tell("Join Hypixel first.")
  if(hosting||flow.pending!=null)return tell("Remove your listing or cancel the pending request first.")
  val expectedEpoch=epoch
  PartyManager.refreshPartyInfo {
   if(epoch!=expectedEpoch)return@refreshPartyInfo
   if(PartyManager.getMembers().isNotEmpty())return@refreshPartyInfo tell("Leave your current party before requesting another. The finder will not leave it for you.")
   call("/join",JsonObject().apply{addProperty("host",party.id)}){value->
    parseRequest(value)?.let{flow.request(it);status="Waiting for ${it.hostName}";seenInvite=null};refreshLater()
   }
  }
 }
 fun cancel(){val request=flow.pending;flow.reset();seenInvite=null;epoch++
  if(request!=null)transport.request("/cancel",JsonObject().apply{addProperty("request",request.id)}){}
 }
 fun remove(){hosting=false;epoch++;sending.clear();transport.request("/remove",JsonObject()){result->if(result.isFailure)status="Listing removal pending expiry"};status="Listing removed"}
 private fun parseRequest(value:JsonObject):FinderRequest?=runCatching {
  fun s(k:String)=value.get(k).asString
  FinderRequest(s("id"),s("host"),s("guest"),s("name"),value.get("expires").asLong,s("status"),s("mode"),value.get("hotspot").asBoolean,s("hostName"))
 }.getOrNull()?.takeIf{it.name.matches(Regex("[A-Za-z0-9_]{1,16}"))&&it.hostName.matches(Regex("[A-Za-z0-9_]{1,16}"))&&FinderMode.from(it.mode)!=null}
 private fun receive(value:JsonObject):Boolean{
  val owner=self() ?: return false
  if(value.get("self")?.asString!=owner)return false
  val version=value.get("version")?.asLong ?: return false
  if(version<stateVersion)return false
  if(value.getAsJsonArray("parties")?.size() !in 0..200 || value.getAsJsonArray("requests")?.size() !in 0..16)return false
  requirementsSupported=value.getAsJsonArray("capabilities")?.any { it.asString=="listing-requirements-v1" }==true
  stateVersion=version
  parties=value.getAsJsonArray("parties")?.takeIf{it.size()<=200}?.mapNotNull { element ->runCatching {
   val p=element.asJsonObject
   FinderParty(p.get("id").asString,p.get("name").asString,p.get("mode").asString,p.get("hotspot").asBoolean,p.getAsJsonArray("members").map{it.asString},p.get("revision").asString,FinderRequirements.readFrom(p))
  }.getOrNull()?.takeIf{it.name.matches(Regex("[A-Za-z0-9_]{1,16}"))&&FinderMode.from(it.mode)!=null&&it.members.size in 1..4}}.orEmpty()
  requests=value.getAsJsonArray("requests")?.takeIf{it.size()<=16}?.mapNotNull{runCatching{parseRequest(it.asJsonObject)}.getOrNull()}.orEmpty()
  flow.pending?.let{previous->requests.firstOrNull{it.id==previous.id}?.let(flow::request) ?: run {if(!flow.waitingForJoin||previous.expires<System.currentTimeMillis()||!parties.any{it.id==previous.host&&it.mode==previous.mode&&it.hotspot==previous.hotspot}){flow.reset();seenInvite=null;status="Request expired or listing removed"}}}
  flow.pending?.let{r->if(parties.none{it.id==r.host&&it.mode==r.mode&&it.hotspot==r.hotspot}){flow.reset();seenInvite=null}}
  invited.entries.removeIf{it.value<=System.currentTimeMillis()}
  return true
 }
 fun tick(client:Minecraft){
  val id=self();if(client.connection==null||id==null||!validServer(client)){if(identity.isNotEmpty())reset();return}
  if(identity!=id||connection!==client.connection){reset();identity=id;connection=client.connection}
  val now=System.currentTimeMillis();transport.tick(active)
  flow.pending?.takeIf{it.expires<=now}?.let{flow.reset();seenInvite=null;status="Request expired"}
  updateCards(client)
  if(!active)return
  val fresh=transport.socketFresh()
  if(pollFailures==0 && socketWasFresh!=fresh){
   nextPoll=if(fresh) maxOf(now,lastPoll+60000) else now
  }
  socketWasFresh=fresh
  if(!busy&&now>=nextPoll){
   lastPoll=now
   nextPoll=now+if(fresh)60000 else 5000
   // This is the scheduled retry, so bypass the manual cooldown check.
   call("/state"){ if(receive(it))pollFailures=0 }
  }
  if(hosting){
   if(PartyManager.hasInfo&&rosterRevision!=PartyManager.revision){rosterRevision=PartyManager.revision;nextPublish=0}
   if(PartyManager.hasInfo&&PartyManager.hasTeammates(client)&&PartyManager.isLeader(client.player!!.uuid.toString())!=true){remove();tell("Finder listing removed after leadership changed.");return}
   if(!busy&&now>=nextPublish){nextPublish=now+30000;publish(hostMode,hostHotspot,background=true,requirements=hostRequirements)}
   val ack=requests.firstOrNull{it.host==id&&it.status=="pending"&&it.id in invited}
   if(ack!=null&&!busy)call("/invited",JsonObject().apply{addProperty("request",ack.id)}){refreshLater()}
   val request=requests.firstOrNull{it.host==id&&it.status=="pending"&&it.expires>now&&it.id !in invited&&it.id !in sending}
   if(request!=null){
    val epochAt=epoch;sending.add(request.id)
    AutomatedCommands.sendFinder(client.connection!!,"p invite ${request.name}",{
     epoch==epochAt&&hosting&&request.expires>System.currentTimeMillis()&&requests.any{it.id==request.id}&&
      PartyManager.hasInfo&&(!PartyManager.hasTeammates(client)||PartyManager.isLeader(client.player!!.uuid.toString())==true)&&
      FinderFlow.hasInviteSeat(PartyManager.withLocal(client.player!!.uuid.toString()).orEmpty().map{it.replace("-","")}.toSet(),
       requests.filter{it.host==id&&it.id in invited}.map{it.guest}.toSet())
    }, dropped={sending.remove(request.id)}){
     sending.remove(request.id);invited[request.id]=request.expires
     // Acknowledge after the command actually sends, never at queue time.
     transport.request("/invited",JsonObject().apply{addProperty("request",request.id)}){result->result.onFailure{status="Invitation sent; confirmation pending"};refreshLater()}
    }
   }
  }
  val host=seenInvite
  if(host!=null&&PartyManager.hasInfo&&flow.acceptInvite(host,now,PartyManager.getMembers().isNotEmpty())){
   val expected=flow.pending;val epochAt=epoch
   AutomatedCommands.sendFinder(client.connection!!,"p accept $host",{epoch==epochAt&&expected!=null&&flow.matchesRequest(expected)&&expected.expires>System.currentTimeMillis()&&PartyManager.hasInfo&&PartyManager.getMembers().isEmpty()}, dropped={if(expected!=null&&flow.matchesRequest(expected))flow.notSent()}){status="Joining $host"}
  }
 }
 private fun currentMembers(client:Minecraft)=client.player?.uuid?.toString()?.let{PartyManager.withLocal(it)}.orEmpty().map{it.replace("-","")}.toSet()
 private fun startCards(leader:String,client:Minecraft){finderLeader=leader;cardRevision=PartyManager.revision;joinCards.start(currentMembers(client))}
 private fun updateCards(client:Minecraft){
  val leader=finderLeader ?: return
  if(!PartyManager.hasInfo||cardRevision==PartyManager.revision)return
  cardRevision=PartyManager.revision
  val actual=PartyManager.getMembers().firstOrNull{PartyManager.isLeader(it)}
  if(!FinderFlow.expectedLeader(leader,actual)){finderLeader=null;joinCards.reset();return}
  val enabled=net.johnceo.sparklingmutuals.config.ConfigManager.finderJoinCards
  val joined=joinCards.observe(currentMembers(client),enabled)-(self() ?: "")
  if(joined.isEmpty())return
  val expectedEpoch=epoch
  net.johnceo.sparklingmutuals.commands.PartyNameSuggestions.namesByIdAsync().whenComplete{names,_ ->client.execute {
   if(epoch!=expectedEpoch||finderLeader!=leader||!net.johnceo.sparklingmutuals.config.ConfigManager.finderJoinCards)return@execute
   for(id in joined){
    val name=names?.get(id) ?: continue
    if(id !in currentMembers(client))continue
    net.johnceo.sparklingmutuals.commands.SparklingLookup.partyFinderCard(name,id){
     epoch==expectedEpoch&&finderLeader==leader&&net.johnceo.sparklingmutuals.config.ConfigManager.finderJoinCards&&id in currentMembers(client)
    }
   }
  }}
 }
 private fun chat(text:String){
  val clean=SafariRules.strip(text).trim()
  FinderFlow.inviter(clean)?.let{if(flow.pending?.hostName.equals(it,true))seenInvite=it}
  FinderFlow.joinedHost(clean)?.let{host->
   if(!flow.joinNotice(host,System.currentTimeMillis()))return
   val expected=flow.pending ?: return
   val epochAt=epoch
   PartyManager.refreshPartyInfo {
    if(epochAt!=epoch||flow.pending?.id!=expected.id)return@refreshPartyInfo
    val client=Minecraft.getInstance()
    val actualLeader=PartyManager.getMembers().firstOrNull{PartyManager.isLeader(it)}
    if(!FinderFlow.expectedLeader(expected.host,actualLeader))return@refreshPartyInfo
    val choice=flow.joined(host,System.currentTimeMillis()) ?: return@refreshPartyInfo
    startCards(expected.host,client)
    SafariFullClear.select(choice.mode);HotspotToggle.set(choice.hotspot, feedback={client.player?.sendSystemMessage(it)})
    tell("Joined $host · ${choice.label}${if(choice.hotspot) " · Hotspot" else ""}")
    status="Joined ${choice.label}";seenInvite=null
   }
  }
 }
 fun reset(){joinCards.reset();finderLeader=null;cardRevision=-1;epoch++;transport.reset();flow.reset();identity="";connection=null;stateVersion=0;requirementsSupported=false;rosterRevision=-1;hosting=false;busy=false;parties=emptyList();requests=emptyList();invited.clear();sending.clear();seenInvite=null;nextPoll=0;lastPoll=0;pollFailures=0;socketWasFresh=false;nextPublish=0}
}
