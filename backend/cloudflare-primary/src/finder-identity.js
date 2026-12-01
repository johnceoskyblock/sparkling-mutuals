import roots from './finder-service-keys.js';
import {certificatePayload,fromBase64,validRsaSubjectPublicKeyInfo,verifyMinecraftCertificate,verifyRsaSha256} from './crypto.js';
import {FinderError,need} from './finder-model.js';
const encoder=new TextEncoder();
function text(value,max){need(typeof value==='string'&&value.length>0&&value.length<=max,'invalid_profile_proof');return value;}
function bytes(value,max){text(value,max*2);need(/^[A-Za-z0-9+/]+={0,2}$/.test(value),'invalid_profile_proof');const result=fromBase64(value);need(result.length<=max,'invalid_profile_proof');return result;}
const hex=value=>Array.from(new Uint8Array(value),b=>b.toString(16).padStart(2,'0')).join('');
async function trustedSignature(keys,signature,payload){
 for(const entry of keys){if(await verifyMinecraftCertificate(fromBase64(entry.publicKey),signature,payload))return true;}
 return false;
}
export async function verifySignedProfile(value,signature,now,trusted=roots){
 text(value,16384);const signed=bytes(signature,512);
 need(await trustedSignature(trusted.profilePropertyKeys,signed,encoder.encode(value)),'invalid_profile_proof');
 const profile=JSON.parse(new TextDecoder('utf-8',{fatal:true}).decode(bytes(value,12288)));
 need(/^[0-9a-f]{32}$/.test(profile.profileId)&&/^[A-Za-z0-9_]{1,16}$/.test(profile.profileName),'invalid_profile_proof');
 need(Number.isSafeInteger(profile.timestamp)&&profile.timestamp<=now+120000&&now-profile.timestamp<=1800000,'stale_profile');
 return profile;
}
export function finderProofPayload(body,challenge){
 // Promise result used by both the verifier and tests; all fields are fixed before signing.
 return payload(body,challenge);
}
async function payload(body,challenge){
 return encoder.encode(['SM-Finder-Profile-v1',challenge.origin,challenge.id,challenge.nonce,body.uuid,body.name,String(body.expiresAt),hex(await crypto.subtle.digest('SHA-256',encoder.encode(body.propertyValue)))].join('\n'));
}
export async function verifyFinderIdentity(body,challenge,now,trusted=roots){
 try{
  need(challenge&&challenge.expiresAt>now&&challenge.expiresAt<=now+60000,'challenge_expired');
  need(/^[0-9a-f]{32}$/.test(challenge.id)&&/^[0-9a-f]{64}$/.test(challenge.nonce),'invalid_profile_proof');
  need(body.challengeId===challenge.id&&typeof body.uuid==='string'&&/^[0-9a-f]{32}$/.test(body.uuid),'invalid_profile_proof');
  need(typeof body.name==='string'&&/^[A-Za-z0-9_]{1,16}$/.test(body.name),'invalid_profile_proof');
  need(Number.isSafeInteger(body.expiresAt)&&body.expiresAt>now&&body.expiresAt<=now+7*86400000,'profile_key_expired');
  const key=bytes(body.publicKey,1024);need(validRsaSubjectPublicKeyInfo(key),'invalid_profile_proof');
  need(await trustedSignature(trusted.playerCertificateKeys,bytes(body.keySignature,512),certificatePayload(body.uuid,body.expiresAt,body.publicKey)),'invalid_profile_proof');
  const profile=await verifySignedProfile(body.propertyValue,body.propertySignature,now,trusted);
  need(profile.profileId===body.uuid&&profile.profileName===body.name,'invalid_profile_proof');
  need(await verifyRsaSha256(key,bytes(body.proof,512),await payload(body,challenge)),'invalid_profile_proof');
  return {id:body.uuid,name:profile.profileName,expiresAt:Math.min(now+600000,body.expiresAt,profile.timestamp+1800000)};
 }catch(error){if(error instanceof FinderError)throw error;throw new FinderError('invalid_profile_proof');}
}

