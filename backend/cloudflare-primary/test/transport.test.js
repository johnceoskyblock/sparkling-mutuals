import test from 'node:test';
import assert from 'node:assert/strict';
import worker from '../src/index.js';
import {SyncRoom,validState} from '../src/sync-room.js';
import {batchFrames,transportVersion,minimumTransport} from '../src/sync-transport.js';
const run='11111111-1111-4111-8111-111111111111',visit='22222222-2222-4222-8222-222222222222';
function fixture(efficient=true) {
 const socket=self=>({attachment:{self,group:'g',runId:run,visitId:visit,modern:true,efficient,completion:true,replayReady:true,
  latest:{},lastSequence:0,lease:{expiresAt:Date.now()+600000}},sent:[],
  deserializeAttachment(){return structuredClone(this.attachment)},serializeAttachment(v){this.attachment=structuredClone(v)},
  send(v){this.sent.push(JSON.parse(v))},close(){assert.fail('unexpected close')}});
 const a=socket('a'),b=socket('b');b.attachment.efficient=false;
 const room=new SyncRoom({getWebSockets:()=>[a,b]});
 return {a,b,room,send:v=>room.webSocketMessage(a,JSON.stringify(v))};
}
test('protocol gate rejects obsolete clients before any bindings or auth are accessed',async()=>{
 const response=await worker.fetch(new Request('https://test/v1/sync'),{SYNC_MIN_PROTOCOL:'3'});
 assert.equal(response.status,426);assert.equal((await response.json()).error,'sync_update_required');
 assert.equal(minimumTransport({}),1);assert.equal(transportVersion(new Headers()),1);
 assert.equal(transportVersion(new Headers({'x-safariutils-sync-protocol':'3'})),3);
 assert.equal(transportVersion(new Headers({'x-safariutils-sync-protocol':'4'})),0);
 assert.throws(()=>minimumTransport({SYNC_MIN_PROTOCOL:'oops'}));
});
test('batch validation is atomic, bounded and forbids urgent/control frames',()=>{
 const n={sequence:2,kind:'N',payload:'1'};
 assert.ok(batchFrames({type:'batch',frames:[n]},validState,1));
 for(const frames of [[],[n,n],Array(9).fill(n),[n,{sequence:3,kind:'S',payload:'1,0,0,0'}],[n,{sequence:3,kind:'N',payload:'bad'}]])
  assert.equal(batchFrames({type:'batch',frames},validState,1),null);
});
test('mixed clients receive ordered ordinary state from a single batch invocation',async()=>{
 const {a,b,send}=fixture();
 await send({type:'batch',frames:[{sequence:1,kind:'N',payload:'1'},{sequence:2,kind:'U',payload:'1,0,0,0,-1,0'}]});
 assert.deepEqual(b.sent.filter(v=>v.type==='state').map(v=>v.kind),['N','U']);
 assert.equal(a.attachment.messagesInWindow,1);assert.equal(a.attachment.lastSequence,2);
 await send({sequence:3,kind:'S',payload:'1,0,1,0'});
 assert.equal(b.sent.at(-1).payload,'1,0,1,0');
});
test('compact completion refresh survives hibernation and recovers missing baselines',async()=>{
 const {a,b,room,send}=fixture();
 const payload=JSON.stringify({version:1,runId:run,visitId:visit,rows:Array.from({length:37},()=>[1,2,3])});
 await send({sequence:1,kind:'C',payload});
 const fresh=new SyncRoom(room.state);
 const refresh=seq=>({sequence:seq,kind:'F',payload:JSON.stringify({version:1,runId:run,visitId:visit,revision:1})});
 await fresh.webSocketMessage(a,JSON.stringify(refresh(2)));
 assert.equal(b.sent.at(-1).kind,'C');assert.equal(JSON.parse(b.sent.at(-1).payload).rows.length,37);
 assert.equal(a.attachment.completionState.revision,1);
 delete a.attachment.completionState;
 await fresh.webSocketMessage(a,JSON.stringify(refresh(3)));
 assert.equal(a.sent.at(-1).type,'completion-resync');
 await fresh.webSocketMessage(a,JSON.stringify({sequence:4,kind:'C',payload}));
 assert.equal(a.attachment.completionState.revision,4);
});
test('obsolete transport cannot use batch extension',async()=>{
 const {a,b,send}=fixture(false);
 await send({type:'batch',frames:[{sequence:1,kind:'N',payload:'1'}]});
 assert.equal(a.attachment.lastSequence,0);assert.equal(b.sent.length,0);
});

test('authenticated renewal extends the existing lease without replay and rejects another account',async()=>{
 const {issueToken}=await import('../src/crypto.js');
 const {a,room,send}=fixture();a.attachment.subject='s'.repeat(43);a.attachment.connectionId='same';
 a.attachment.lease={id:'lease',expiresAt:Date.now()+100000};
 let calls=0;room.env={AUTH_TOKEN_SECRET:'test-only',SYNC_ADMISSION:{idFromName:x=>x,get:()=>({fetch:async(url,options)=>{
   calls++;assert.ok(url.endsWith('/sync-renew'));assert.equal(JSON.parse(options.body).id,'lease');
   return Response.json({id:'lease',expiresAt:Date.now()+600000});}})}};
 const token=await issueToken(room.env,a.attachment.subject);
 await send({type:'renew',token});
 assert.equal(calls,1);assert.equal(a.attachment.connectionId,'same');assert.equal(a.attachment.runId,run);
 assert.equal(a.sent.at(-1).type,'renewed');assert.ok(!a.sent.some(v=>v.type==='replay-complete'));
 await send({type:'renew',token});assert.equal(calls,1,'early retry does not call global lease storage');
 a.attachment.lease.expiresAt=Date.now()+100000;
 let closed=false;room.terminate=()=>{closed=true;};
 await send({type:'renew',token:await issueToken(room.env,'z'.repeat(43))});
 assert.equal(closed,true);assert.equal(calls,1,'wrong account never reaches lease store');
});
