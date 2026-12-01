package net.johnceo.sparklingmutuals.partyfinder

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.security.MessageDigest
import java.util.Base64

internal data class FinderCertificate(val expiresAt:Long,val publicKey:String,val signature:String)

/** Public fields only. Signing stays with Minecraft's key manager; no key files or access tokens. */
internal object FinderIdentity {
 fun request(challenge:JsonObject,certificate:FinderCertificate,profile:JsonObject,uuid:String,name:String,now:Long,origin:String,sign:(ByteArray)->ByteArray):JsonObject {
  require(challenge.get("method")?.asString=="profile-key-v1"){"profile_proof_unsupported"}
  require(challenge.get("origin")?.asString==origin){"invalid_profile_proof"}
  val id=challenge.get("challengeId").asString;val nonce=challenge.get("nonce").asString
  require(id.matches(Regex("[0-9a-f]{32}"))&&nonce.matches(Regex("[0-9a-f]{64}"))){"invalid_profile_proof"}
  // The Worker enforces the exact TTL on its own clock.
  require(challenge.get("expiresAt").asLong in (now-120000)..(now+180000)){"challenge_expired"}
  require(certificate.expiresAt in (now+1)..(now+7*86400000L)){"profile_key_expired"}
  require(uuid.matches(Regex("[0-9a-f]{32}"))&&name.matches(Regex("[A-Za-z0-9_]{1,16}"))){"invalid_profile_proof"}
  require(profile.get("id")?.asString==uuid&&profile.get("name")?.asString==name){"account_changed"}
  val prop=profile.getAsJsonArray("properties").map{it.asJsonObject}.filter{it.get("name")?.asString=="textures"}.single()
  val value=prop.get("value").asString;val signature=prop.get("signature").asString
  require(value.length in 1..16384&&signature.length in 1..1024&&certificate.publicKey.length in 1..2048&&certificate.signature.length in 1..1024){"invalid_profile_proof"}
  val identity=JsonParser.parseString(Base64.getDecoder().decode(value).toString(Charsets.UTF_8)).asJsonObject
  require(identity.get("profileId").asString==uuid&&identity.get("profileName").asString==name){"account_changed"}
  val timestamp=identity.get("timestamp").asLong
  require(timestamp<=now+120000&&now-timestamp<=1800000){"stale_profile"}
  val digest=MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it)}
  val payload=listOf("SM-Finder-Profile-v1",origin,id,nonce,uuid,name,certificate.expiresAt.toString(),digest).joinToString("\n").toByteArray(Charsets.UTF_8)
  return JsonObject().apply{
   addProperty("uuid",uuid);addProperty("name",name);addProperty("challengeId",id);addProperty("expiresAt",certificate.expiresAt)
   addProperty("publicKey",certificate.publicKey);addProperty("keySignature",certificate.signature)
   addProperty("propertyValue",value);addProperty("propertySignature",signature);addProperty("proof",Base64.getEncoder().encodeToString(sign(payload)))
  }
 }
}
