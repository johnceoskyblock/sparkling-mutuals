package net.johnceo.sparklingmutuals.partyfinder

import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.Base64

class FinderIdentityTest {
 private val origin="https://sm-safari-sync-primary.ethan-desnousse.workers.dev/v1/party-finder"
 private val now=1800000000000L
 private val id="1".repeat(32)
 private fun challenge()=JsonParser.parseString("""{"method":"profile-key-v1","challengeId":"${"a".repeat(32)}","nonce":"${"b".repeat(64)}","origin":"$origin","expiresAt":${now+60000}}""").asJsonObject
 private fun profile()=JsonParser.parseString("""{"id":"$id","name":"Player_1","properties":[{"name":"textures","value":"${Base64.getEncoder().encodeToString("""{"profileId":"$id","profileName":"Player_1","timestamp":$now}""".toByteArray())}","signature":"AQID"}]}""").asJsonObject
 @Test fun `proof body is account origin and challenge bound and contains no private material`() {
  var signed=""
  val skewedChallenge=challenge().apply{addProperty("expiresAt",now+76000)}
  val result=FinderIdentity.request(skewedChallenge,FinderCertificate(now+3600000,"AQID","BAUG"),profile(),id,"Player_1",now,origin){signed=it.toString(Charsets.UTF_8);byteArrayOf(1,2,3)}
  assertTrue(signed.startsWith("SM-Finder-Profile-v1\n$origin\n${"a".repeat(32)}\n${"b".repeat(64)}\n$id\nPlayer_1\n${now+3600000}\n"))
  assertEquals(64,signed.substringAfterLast('\n').length)
  assertEquals("AQID",result.get("proof").asString)
  assertEquals(setOf("uuid","name","challengeId","expiresAt","publicKey","keySignature","propertyValue","propertySignature","proof"),result.keySet())
 }
 @Test fun `rejects unsupported expired or foreign challenges and mismatched profile before signing`() {
  for(field in listOf("method","origin","challengeId","nonce")){
   val c=challenge();c.addProperty(field,"wrong");assertThrows(Exception::class.java){FinderIdentity.request(c,FinderCertificate(now+3600000,"AQID","BAUG"),profile(),id,"Player_1",now,origin){throw AssertionError("Must not sign")}}
  }
  assertThrows(Exception::class.java){FinderIdentity.request(challenge(),FinderCertificate(now-1,"AQID","BAUG"),profile(),id,"Player_1",now,origin){byteArrayOf()}}
  assertThrows(Exception::class.java){FinderIdentity.request(challenge(),FinderCertificate(now+3600000,"AQID","BAUG"),profile(),id,"Another",now,origin){byteArrayOf()}}
  val stale=profile();stale.getAsJsonArray("properties")[0].asJsonObject.addProperty("value",Base64.getEncoder().encodeToString("""{"profileId":"$id","profileName":"Player_1","timestamp":${now-1800001}}""".toByteArray()))
  assertThrows(Exception::class.java){FinderIdentity.request(challenge(),FinderCertificate(now+3600000,"AQID","BAUG"),stale,id,"Player_1",now,origin){byteArrayOf()}}
 }
}
