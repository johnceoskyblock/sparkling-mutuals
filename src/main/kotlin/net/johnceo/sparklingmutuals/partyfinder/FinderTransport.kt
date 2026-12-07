package net.johnceo.sparklingmutuals.partyfinder

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocket
import java.time.Duration
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.TimeUnit
import java.util.Base64
import java.security.Signature
import net.minecraft.client.Minecraft

/** Per-operation callbacks return on the game thread. Credentials remain memory-only. */
internal class FinderTransport {
 companion object {const val ORIGIN="https://sm-safari-sync-primary.ethan-desnousse.workers.dev";const val PREFIX="/v1/party-finder"}
 private val executor=java.util.concurrent.Executors.newSingleThreadExecutor{Thread(it,"SM party finder requests").apply{isDaemon=true}}
 private val http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
 private var token="";private var owner="";private var tokenUntil=0L
 @Volatile private var generation=0L
 @Volatile private var socket:WebSocket?=null
 @Volatile private var connecting=false
 @Volatile private var retryAt=0L
 private val incoming=ArrayBlockingQueue<Pair<WebSocket,JsonObject>>(16)
 private var readySocket:WebSocket?=null
 private var appliedSocket:WebSocket?=null
 private var lastSnapshot=0L
 private var nextPing=0L
 private var socketFailures=0
 var onState:(JsonObject)->Boolean={false}
 private fun monotonicMillis()=TimeUnit.NANOSECONDS.toMillis(System.nanoTime())
 fun socketFresh():Boolean=socket!=null && socket===readySocket && monotonicMillis()-lastSnapshot<45000

 private fun disconnect(ws:WebSocket){
  if(socket===ws){socket=null;readySocket=null;socketJoinSupported=false;ws.abort()}
 }

 private fun scheduleReconnect(now:Long){
  val delay=retryDelayMillis(socketFailures++)
  retryAt=now+delay
 }

 internal class HttpFailure(message:String,val retryAfterMillis:Long):IllegalStateException(message)

 private fun retryAfter(response:HttpResponse<*>):Long {
  val value=response.headers().firstValue("Retry-After").orElse("")
  value.toLongOrNull()?.let { return it.coerceIn(0,Long.MAX_VALUE/1000)*1000 }
  return runCatching {
   (java.time.ZonedDateTime.parse(value,java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
    .toInstant().toEpochMilli()-System.currentTimeMillis()).coerceAtLeast(0)
  }.getOrDefault(0)
 }
 private data class SocketJoin(val id:String,val host:String,val expires:Long,val done:(Result<JsonObject>)->Unit)
 @Volatile private var socketJoinSupported=false
 private var socketJoin:SocketJoin?=null
 fun requestJoin(host:String,done:(Result<JsonObject>)->Unit) {
  val ws=socket
  if(ws==null || !socketJoinSupported || token.isEmpty() || System.currentTimeMillis()>=tokenUntil || socketJoin!=null){request("/join",JsonObject().apply{addProperty("host",host)},done);return}
  val id=java.util.UUID.randomUUID().toString().replace("-","")
  val pending=SocketJoin(id,host,System.currentTimeMillis()+2000,done)
  socketJoin=pending
  val message=JsonObject().apply{addProperty("type","join");addProperty("requestId",id);addProperty("host",host)}
  try { ws.sendText(message.toString(),true).whenComplete { _,error -> if(error!=null)Minecraft.getInstance().execute { if(socketJoin===pending)fallbackJoin(pending) } } } catch (_:Exception) { fallbackJoin(pending) }
 }
 private fun fallbackJoin(pending:SocketJoin){
  if(socketJoin!==pending)return
  socketJoin=null
  request("/join",JsonObject().apply{addProperty("host",pending.host)},pending.done)
 }
 private fun call(path:String,body:JsonObject?,auth:String=""):JsonObject {
  val request=HttpRequest.newBuilder(URI.create(ORIGIN+PREFIX+path)).timeout(Duration.ofSeconds(15))
  if(auth.isNotEmpty())request.header("Authorization","Bearer $auth")
  if(body==null)request.GET() else request.header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body.toString()))
  val response=http.send(request.build(),HttpResponse.BodyHandler { net.johnceo.sparklingmutuals.skyblock.market.LimitedStringSubscriber(512000) })
  check(response.body().length<=512000){"Party finder response too large"}
  val value=runCatching{JsonParser.parseString(response.body()).asJsonObject}.getOrNull() ?: error("Party finder unavailable")
  if(response.statusCode() !in 200..299)throw HttpFailure(value.get("error")?.asString ?: "Party finder unavailable",retryAfter(response))
  return value
 }
 fun request(path:String,body:JsonObject?=null,done:(Result<JsonObject>)->Unit) {
  val client=Minecraft.getInstance();val player=client.player ?: return done(Result.failure(IllegalStateException("Join Hypixel first")))
  val connection=client.connection;val user=client.user;val account=user.profileId.toString().replace("-","");val epoch=generation
  val keyPair=client.profileKeyPairManager.prepareKeyPair()
  CompletableFuture.supplyAsync({
   synchronized(this) {
    check(epoch==generation){"Request cancelled"}
    if(owner!=account||System.currentTimeMillis()>=tokenUntil){
     val pair=keyPair.get(10,TimeUnit.SECONDS).orElseThrow{IllegalStateException("profile_key_unavailable")}
     val data=pair.publicKey().data()
     val certificate=FinderCertificate(data.expiresAt().toEpochMilli(),Base64.getEncoder().encodeToString(data.key().encoded),Base64.getEncoder().encodeToString(data.keySignature()))
     // Public profile data needs no bearer token; the Worker verifies Mojang's signature.
     val profileRequest=HttpRequest.newBuilder(URI.create("https://sessionserver.mojang.com/session/minecraft/profile/$account?unsigned=false"))
      .timeout(Duration.ofSeconds(10)).header("Accept","application/json").GET().build()
     val profileResponse=http.send(profileRequest,HttpResponse.BodyHandler { net.johnceo.sparklingmutuals.skyblock.market.LimitedStringSubscriber(16384) })
     check(profileResponse.statusCode()==200){"profile_lookup_unavailable"}
     val profile=JsonParser.parseString(profileResponse.body()).asJsonObject
     val challenge=call("/auth/start",JsonObject().apply{addProperty("method","profile-key-v1")})
     check(epoch==generation){"Request cancelled"}
     val proof=FinderIdentity.request(challenge,certificate,profile,account,user.name,System.currentTimeMillis(),ORIGIN+PREFIX){payload->
      Signature.getInstance("SHA256withRSA").run{initSign(pair.privateKey());update(payload);sign()}
     }
     val identity=call("/auth/profile",proof)
     check(identity.get("self")?.asString==account&&epoch==generation){"Account changed"}
     token=identity.get("token").asString;owner=account
     tokenUntil=minOf(identity.get("expiresAt").asLong-10000,System.currentTimeMillis()+540000)
    }
    call(path,body,token)
   }
  },executor).whenComplete { result,error -> client.execute {
   if(epoch!=generation)return@execute
   if(client.player?.uuid!=player.uuid||client.connection!==connection||client.user.profileId!=user.profileId){done(Result.failure(IllegalStateException("Game context changed")));return@execute}
   if(error!=null){if(error.cause?.message=="unauthorized")tokenUntil=0;done(Result.failure(error.cause ?: error))}else done(Result.success(result))
  } }
 }
 fun tick(active:Boolean) {
  if(!active && socketJoin==null){socket?.let(::disconnect);incoming.clear();return}
  while(true){
   val (source,item)=incoming.poll() ?: break
   if(source!==socket)continue
   if(runCatching{item.get("type")?.asString}.getOrNull()=="join-result") {
    val pending=socketJoin
    if(pending!=null && item.get("requestId")?.asString==pending.id){
     socketJoin=null
     val error=item.get("error")?.asString
     val response=runCatching{item.getAsJsonObject("request")}.getOrNull()
     if(error!=null)pending.done(Result.failure(IllegalStateException(error)))
     else if(response!=null){item.get("stateVersion")?.let{response.add("stateVersion",it)};pending.done(Result.success(response))}
     else pending.done(Result.failure(IllegalStateException("invalid_join_response")))
    }
   } else {
    socketJoinSupported=runCatching{item.getAsJsonArray("capabilities")?.any{it.asString=="socket-join-v1"}==true}.getOrDefault(false)
    val negotiated=runCatching{item.getAsJsonArray("capabilities")?.any{it.asString=="finder-snapshot-events-v1"}==true}.getOrDefault(false)
    if(runCatching{onState(item)}.getOrDefault(false)){
     appliedSocket=source
     socketFailures=0
     if(negotiated){
      lastSnapshot=monotonicMillis()
      if(readySocket!==source){readySocket=source;nextPing=lastSnapshot+15000}
     }else readySocket=null
    }
   }
  }
  socketJoin?.takeIf{System.currentTimeMillis()>=it.expires}?.let(::fallbackJoin)
  val now=monotonicMillis()
  socket?.let { ws ->
   if((readySocket===ws && !socketFresh()) || (appliedSocket!==ws && now>=retryAt+45000)){
    disconnect(ws);scheduleReconnect(now)
   }else if(readySocket===ws && now>=nextPing){
    nextPing=now+15000
    runCatching { ws.sendText("ping",true) }.onFailure { disconnect(ws);scheduleReconnect(now) }
   }
  }
  if(socket!=null||connecting||now<retryAt||token.isEmpty()||System.currentTimeMillis()>=tokenUntil)return
  connecting=true;scheduleReconnect(now);val epoch=generation
  http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(10)).header("Authorization","Bearer $token")
   .buildAsync(URI.create(ORIGIN.replace("https://","wss://")+PREFIX+"/events"),object:WebSocket.Listener {
    private val buffer=StringBuilder()
    override fun onOpen(ws:WebSocket){if(epoch!=generation){ws.abort();return};socketJoinSupported=false;socket=ws;ws.request(1)}
    override fun onText(ws:WebSocket,data:CharSequence,last:Boolean):CompletionStage<*>? {
     if(epoch!=generation||ws!==socket){ws.abort();return null}
     if(buffer.length+data.length>512000){ws.abort();if(socket===ws)socket=null;return null};buffer.append(data)
     if(last){val item=runCatching{JsonParser.parseString(buffer.toString()).asJsonObject}.getOrNull();buffer.setLength(0)
      if(item==null||!incoming.offer(ws to item)){ws.abort();socket=null;incoming.clear()}}
     ws.request(1);return null
    }
    override fun onClose(ws:WebSocket,code:Int,reason:String):CompletionStage<*>?{if(socket===ws)socket=null;return null}
    override fun onError(ws:WebSocket,error:Throwable){if(socket===ws)socket=null}
   }).whenComplete { ws,error -> if(epoch==generation){connecting=false;if(error!=null){socket=null;val failure=error.cause as? java.net.http.WebSocketHandshakeException;if(failure!=null)retryAt=maxOf(retryAt,monotonicMillis()+retryAfter(failure.response).coerceAtMost(Long.MAX_VALUE/2))}}else ws?.abort() }
 }
 fun reset(){socketJoin=null;socketJoinSupported=false;generation++;socket?.abort();socket=null;connecting=false;retryAt=0;socketFailures=0;readySocket=null;appliedSocket=null;incoming.clear();token="";owner="";tokenUntil=0}
}
