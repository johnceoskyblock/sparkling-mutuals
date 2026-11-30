import test from 'node:test';
import assert from 'node:assert/strict';
import {generateKeyPairSync,sign} from 'node:crypto';
import {readFileSync} from 'node:fs';
import {certificatePayload} from '../src/crypto.js';
import {verifyFinderIdentity,finderProofPayload,verifySignedProfile} from '../src/finder-identity.js';
const pair=()=>generateKeyPairSync('rsa',{modulusLength:2048});
const root=pair(),player=pair(),now=1800000000000;
const der=key=>key.export({format:'der',type:'spki'}).toString('base64');
const roots={playerCertificateKeys:[{publicKey:der(root.publicKey)}],profilePropertyKeys:[{publicKey:der(root.publicKey)}]};
async function fixture(){
 const challenge={id:'a'.repeat(32),nonce:'b'.repeat(64),origin:'https://example.test/v1/party-finder',expiresAt:now+60000};
 const body={uuid:'1'.repeat(32),name:'Player_1',challengeId:challenge.id,expiresAt:now+3600000,publicKey:der(player.publicKey)};
 body.keySignature=sign('RSA-SHA1',certificatePayload(body.uuid,body.expiresAt,body.publicKey),root.privateKey).toString('base64');
 body.propertyValue=Buffer.from(JSON.stringify({profileId:body.uuid,profileName:body.name,timestamp:now-1000})).toString('base64');
 body.propertySignature=sign('RSA-SHA1',Buffer.from(body.propertyValue),root.privateKey).toString('base64');
 body.proof=sign('RSA-SHA256',await finderProofPayload(body,challenge),player.privateKey).toString('base64');
 return {body,challenge};
}
test('certificate ownership and signed name are both required; expiry follows shortest proof',async()=>{
 const {body,challenge}=await fixture();assert.deepEqual(await verifyFinderIdentity(body,challenge,now,roots),{id:body.uuid,name:body.name,expiresAt:now+600000});
 await assert.rejects(verifyFinderIdentity(body,challenge,now));
});
test('reject identity, challenge, expiry, signature and trust substitutions',async()=>{
 for(const mutate of [b=>b.uuid='2'.repeat(32),b=>b.name='Other',b=>b.challengeId='c'.repeat(32),b=>b.expiresAt=now-1,b=>b.publicKey='bad',b=>b.keySignature=Buffer.alloc(256).toString('base64'),b=>b.propertySignature=Buffer.alloc(256).toString('base64'),b=>b.proof=Buffer.alloc(256).toString('base64'),b=>b.propertyValue+='A',b=>b.name='X'.repeat(17000)]){
  const {body,challenge}=await fixture();mutate(body);await assert.rejects(verifyFinderIdentity(body,challenge,now,roots));
 }
 for(const change of [{origin:'https://other.test'}, {nonce:'c'.repeat(64)}, {expiresAt:now-1}]){const f=await fixture();await assert.rejects(verifyFinderIdentity(f.body,{...f.challenge,...change},now,roots));}
});
test('signed public property alone cannot authenticate; stale and future properties fail',async()=>{
 for(const timestamp of [now-1800001,now+120001]){const f=await fixture();f.body.propertyValue=Buffer.from(JSON.stringify({profileId:f.body.uuid,profileName:f.body.name,timestamp})).toString('base64');f.body.propertySignature=sign('RSA-SHA1',Buffer.from(f.body.propertyValue),root.privateKey).toString('base64');f.body.proof=sign('RSA-SHA256',await finderProofPayload(f.body,f.challenge),player.privateKey).toString('base64');await assert.rejects(verifyFinderIdentity(f.body,f.challenge,now,roots));}
 const f=await fixture();delete f.body.proof;await assert.rejects(verifyFinderIdentity(f.body,f.challenge,now,roots));
});
test('real Mojang signed public UUID and name fixture verifies against bundled roots',async()=>{
 const profile=JSON.parse(readFileSync(new URL('./fixtures/mojang-public-profile.json',import.meta.url)));
 const prop=profile.properties.find(p=>p.name==='textures');const value=JSON.parse(Buffer.from(prop.value,'base64'));
 const verified=await verifySignedProfile(prop.value,prop.signature,value.timestamp+1000);
 assert.equal(verified.profileId,profile.id);assert.equal(verified.profileName,profile.name);
});

