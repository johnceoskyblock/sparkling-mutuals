import test from 'node:test';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';
import {pathToFileURL,fileURLToPath} from 'node:url';
import {readdirSync} from 'node:fs';
import {issueToken} from '../src/finder-auth.js';
const require=createRequire(import.meta.url),wrangler=createRequire(require.resolve('wrangler/package.json'));
const {Miniflare,convertV4MiniflareOptions}=await import(pathToFileURL(wrangler.resolve('miniflare')));
const root=fileURLToPath(new URL('..',import.meta.url));
const modules=[fileURLToPath(new URL('finder-fixture.js',import.meta.url)),...readdirSync(new URL('../src/',import.meta.url)).filter(n=>n.endsWith('.js')).map(n=>fileURLToPath(new URL('../src/'+n,import.meta.url)))];
const secret='finder-test-secret-not-for-deployment-123456',origin='https://finder.local.test',base=origin+'/v1/party-finder';
const make=enabled=>new Miniflare(convertV4MiniflareOptions({modules:modules.map(path=>({type:'ESModule',path})),modulesRoot:root,compatibilityDate:'2026-10-03',bindings:{FINDER_ENABLED:enabled?'true':'false',FINDER_TOKEN_SECRET:secret,ROOM_LOCAL_COORDINATION:'true',SYNC_MIN_PROTOCOL:'3'},durableObjects:Object.fromEntries(Object.entries({FINDER:'FinderTest',AUTH_NONCE:'AuthNonce',SYNC_ROOM:'SyncRoom',PARTY_COORDINATION:'PartyCoordination',SYNC_ADMISSION:'SyncAdmission'}).map(([k,className])=>[k,{className,useSQLite:true}]))}));
const mf=make(true),sockets=[];let next=0;
const call=(path,body,token='',service=mf)=>service.dispatchFetch(base+path,{method:body===undefined?'GET':'POST',headers:{'Content-Type':'application/json',Authorization:'Bearer '+token},...(body===undefined?{}:{body:JSON.stringify(body)})});
async function actor(){const index=++next,name='User'+index;const start=await call('/auth/start',{});assert.equal(start.status,200);const {serverId}=await start.json();const response=await call('/auth/finish',{name,serverId});assert.equal(response.status,200);const value=await response.json();assert.equal(value.self,(index+1).toString(16).padStart(32,'0'));return {...value,serverId}}
const publish=(a,mode='unique',members=[a.self])=>call('/publish',{mode,hotspot:true,members},a.token);
const state=a=>call('/state',undefined,a.token).then(r=>r.json());
const pause=ms=>new Promise(r=>setTimeout(r,ms));
async function until(fn){for(let i=0;i<100;i++){if(fn())return;await pause(20)}throw Error('Socket update timeout')}
try{
 await test('profile-key method issues isolated bounded challenges and consumes failed finishes once',async()=>{
  const start=await call('/auth/start',{method:'profile-key-v1'});assert.equal(start.status,200);
  const challenge=await start.json();assert.match(challenge.challengeId,/^[0-9a-f]{32}$/);assert.match(challenge.nonce,/^[0-9a-f]{64}$/);
  const body={challengeId:challenge.challengeId};
  assert.equal((await (await call('/auth/profile',body)).json()).error,'invalid_profile_proof');
  assert.equal((await (await call('/auth/profile',body)).json()).error,'challenge_expired');
  assert.equal((await call('/auth/start',{method:'unknown'})).status,400);
 });
 await test('feature gate leaves existing primary healthy',async()=>{const disabled=make(false);try{assert.equal((await call('/auth/start',{},'',disabled)).status,503);assert.equal((await disabled.dispatchFetch(origin+'/v1/health')).status,200);const response=await disabled.dispatchFetch(origin+'/v1/auth/uuid/session',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({uuid:'e'.repeat(32)})});assert.equal(response.status,200)}finally{await disabled.dispose()}});
 await test('verified challenge is consumed once and canonical identity owns listing',async()=>{const a=await actor();assert.equal((await call('/auth/finish',{name:a.name,serverId:a.serverId})).status,400);const r=await call('/publish',{mode:'unique',hotspot:true,members:[a.self],name:'Imposter',self:'f'.repeat(32)},a.token);assert.equal(r.status,200);assert.equal((await r.json()).name,a.name);await call('/remove',{},a.token)});
 await test('failed name proof consumes its challenge too',async()=>{const {serverId}=await (await call('/auth/start',{})).json();assert.equal((await call('/auth/finish',{name:'Mismatch',serverId})).status,400);assert.equal((await call('/auth/finish',{name:'User99',serverId})).status,400)});
 await test('UUID-only sync bearer cannot own Finder listings',async()=>{const a=await actor();const sync=await mf.dispatchFetch(origin+'/v1/auth/uuid/session',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({uuid:a.self})});const {token}=await sync.json();assert.equal((await publish({...a,token})).status,401)});
 await test('missing expired other-audience and forged Finder bearers are rejected',async()=>{const a=await actor();for(const token of ['',await issueToken(a.self,secret,base,Date.now()-700000),await issueToken(a.self,secret,origin,Date.now()),a.token+'x'])assert.equal((await publish({...a,token})).status,401)});
 await test('owner alone acknowledges and unrelated users cannot cancel',async()=>{const a=await actor(),b=await actor(),c=await actor();await publish(a);const request=await (await call('/join',{host:a.self},b.token)).json();assert.equal((await call('/invited',{request:request.id},b.token)).status,400);await call('/cancel',{request:request.id},c.token);assert.equal((await state(b)).requests.length,1);assert.equal((await call('/invited',{request:request.id},a.token)).status,200);assert.equal((await state(b)).requests[0].status,'invited');await call('/cancel',{request:request.id},b.token);assert.equal((await state(b)).requests.length,0);await call('/remove',{},a.token)});
 await test('states reveal requests only to their host or guest',async()=>{const a=await actor(),b=await actor(),c=await actor();await publish(a);await call('/join',{host:a.self},b.token);assert.equal((await state(a)).requests.length,1);assert.equal((await state(b)).requests.length,1);assert.equal((await state(c)).requests.length,0);await call('/remove',{},a.token)});
 await test('complete atomic reservations prevent four concurrent applicants taking three seats',async()=>{const a=await actor(),guests=await Promise.all([0,1,2,3].map(()=>actor()));await publish(a);const results=await Promise.all(guests.map(g=>call('/join',{host:a.self},g.token)));assert.equal(results.filter(r=>r.status===200).length,3);assert.equal(results.filter(r=>r.status===400).length,1);await call('/remove',{},a.token)});
 await test('listing edits invalidate requests and roster refresh consumes joined seats',async()=>{const a=await actor(),b=await actor();await publish(a);await call('/join',{host:a.self},b.token);await publish(a,'warp_doom');assert.equal((await state(b)).requests.length,0);await call('/join',{host:a.self},b.token);await publish(a,'warp_doom',[a.self,b.self]);assert.equal((await state(b)).requests.length,0);await call('/remove',{},a.token)});
 await test('streamed bodies are bounded and malformed drafts rejected',async()=>{const a=await actor();assert.equal((await mf.dispatchFetch(base+'/publish',{method:'POST',headers:{Authorization:'Bearer '+a.token},body:' '.repeat(5000)})).status,400);assert.equal((await call('/publish',{mode:'p kick',hotspot:true,members:[a.self]},a.token)).status,400);assert.equal((await call('/publish',{mode:'unique',hotspot:true,members:[a.self,a.self]},a.token)).status,400)});
 await test('mutation replies and snapshots keep monotonic versions',async()=>{const a=await actor(),b=await actor();const p=await (await publish(a)).json();const j=await (await call('/join',{host:a.self},b.token)).json();assert.ok(j.stateVersion>p.stateVersion);assert.equal((await state(b)).version,j.stateVersion);await call('/remove',{},a.token)});
 await test('socket join reserves and delivers the same result to guest and host',async()=>{
  const host=await actor(),guest=await actor(),hostFrames=[],guestFrames=[];await publish(host);
  assert.ok((await state(guest)).capabilities.includes('socket-join-v1'));
  for(const [a,frames] of [[host,hostFrames],[guest,guestFrames]]){const response=await mf.dispatchFetch(base+'/events',{headers:{Upgrade:'websocket',Authorization:'Bearer '+a.token}});assert.equal(response.status,101);const ws=response.webSocket;ws.addEventListener('message',e=>frames.push(JSON.parse(e.data)));ws.accept();sockets.push(ws);a.ws=ws}
  guest.ws.send(JSON.stringify({type:'join',requestId:'a'.repeat(32),host:host.self}));
  await until(()=>guestFrames.some(f=>f.type==='join-result'));
  const result=guestFrames.find(f=>f.type==='join-result');assert.equal(result.requestId,'a'.repeat(32));assert.equal(result.request.host,host.self);
  await until(()=>hostFrames.some(f=>f.requests?.some(r=>r.guest===guest.self)));
  const retry=await (await call('/join',{host:host.self},guest.token)).json();
  assert.equal(retry.id,result.request.id);assert.equal((await state(guest)).requests.length,1);
  guest.ws.send(JSON.stringify({type:'join',requestId:'b'.repeat(32),host:guest.self}));
  await until(()=>guestFrames.some(f=>f.type==='join-result' && f.requestId==='b'.repeat(32)));
  assert.ok(guestFrames.find(f=>f.requestId==='b'.repeat(32)).error);
  await call('/cancel',{request:result.request.id},guest.token);await call('/remove',{},host.token);
 });
 await test('listing requirements round-trip through HTTP, events, heartbeat and edits without join enforcement',async()=>{
  const host=await actor(),guest=await actor(),frames=[];
  const response=await mf.dispatchFetch(base+'/events',{headers:{Upgrade:'websocket',Authorization:'Bearer '+guest.token}});
  assert.equal(response.status,101);const ws=response.webSocket;ws.addEventListener('message',e=>frames.push(JSON.parse(e.data)));ws.accept();sockets.push(ws);
  const draft={mode:'unique',hotspot:true,members:[host.self],minimumSafariLevel:42,requiredGear:['majestic_belt','eagle_pet']};
  const created=await (await call('/publish',draft,host.token)).json();
  assert.equal(created.minimumSafariLevel,42);assert.deepEqual(created.requiredGear,['eagle_pet','majestic_belt']);
  const snapshot=await state(guest);assert.ok(snapshot.capabilities.includes('listing-requirements-v1'));
  assert.equal(snapshot.parties.find(p=>p.id===host.self).minimumSafariLevel,42);
  await until(()=>frames.some(f=>f.parties?.some(p=>p.id===host.self&&p.minimumSafariLevel===42)));
  const request=await (await call('/join',{host:host.self},guest.token)).json();assert.equal(request.host,host.self);
  const refresh=await (await call('/publish',{...draft,requiredGear:['eagle_pet','majestic_belt']},host.token)).json();
  assert.equal(refresh.revision,created.revision);assert.equal((await state(guest)).requests[0].id,request.id);
  const updated=await (await call('/publish',{...draft,minimumSafariLevel:43},host.token)).json();
  assert.notEqual(updated.revision,created.revision);assert.equal((await state(guest)).requests.length,0);
  const cleared=await (await call('/publish',{mode:'unique',hotspot:true,members:[host.self]},host.token)).json();
  assert.equal(cleared.minimumSafariLevel,undefined);assert.deepEqual(cleared.requiredGear,[]);
  assert.equal((await call('/join',{host:host.self},guest.token)).status,200,'legacy join stays valid');
  await call('/remove',{},host.token);
 });
 await test('malformed optional requirements cannot replace an existing listing',async()=>{
  const host=await actor();await publish(host);const before=(await state(host)).parties.find(p=>p.id===host.self);
  for(const extra of [{minimumSafariLevel:0},{minimumSafariLevel:null},{minimumSafariLevel:1.5},{requiredGear:['unknown']},{requiredGear:['eagle_pet','eagle_pet']}]){
   assert.equal((await call('/publish',{mode:'unique',hotspot:true,members:[host.self],...extra},host.token)).status,400);
   assert.equal((await state(host)).parties.find(p=>p.id===host.self).revision,before.revision);
  }
  await call('/remove',{},host.token);
 });
 await test('authenticated Finder events replace the server socket without losing its listing',async()=>{
  const a=await actor(),b=await actor(),frames=[];
  const first=await mf.dispatchFetch(base+'/events',{headers:{Upgrade:'websocket',Authorization:'Bearer '+a.token}});
  assert.equal(first.status,101);const ws=first.webSocket;
  ws.addEventListener('message',e=>frames.push(JSON.parse(e.data)));ws.accept();sockets.push(ws);
  await publish(a);await call('/join',{host:a.self},b.token);
  await until(()=>frames.some(f=>f.requests.some(r=>r.guest===b.self)));
  const request=(await state(b)).requests[0],nextFrames=[];
  const second=await mf.dispatchFetch(base+'/events',{headers:{Upgrade:'websocket',Authorization:'Bearer '+a.token}});
  assert.equal(second.status,101);second.webSocket.addEventListener('message',e=>nextFrames.push(JSON.parse(e.data)));second.webSocket.accept();sockets.push(second.webSocket);
  // Miniflare's client proxy may defer the old close event; check the server's live set instead.
  const active=await (await call('/__test_sockets',undefined,a.token)).json();
  assert.equal(active.filter(s=>s.self===a.self&&s.state===1).length,1);
  assert.equal((await state(a)).parties.find(p=>p.id===a.self).name,a.name);
  const canceled=await (await call('/cancel',{request:request.id},b.token)).json();
  await until(()=>nextFrames.some(f=>f.version===canceled.stateVersion&&f.requests.length===0));
  await call('/remove',{},a.token);
 });
}finally{for(const ws of sockets)try{ws.close()}catch{};await mf.dispose()}
