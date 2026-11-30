import assert from "node:assert/strict";
import { createRequire } from "node:module";
import { pathToFileURL, fileURLToPath } from "node:url";
import { readdirSync } from "node:fs";
import { gzipSync } from "node:zlib";
const require = createRequire(import.meta.url);
const wranglerRequire = createRequire(require.resolve("wrangler/package.json"));
const { Miniflare, convertV4MiniflareOptions } = await import(pathToFileURL(wranglerRequire.resolve("miniflare")));
const root = fileURLToPath(new URL("..", import.meta.url));
const paths = [fileURLToPath(new URL("fixture.js", import.meta.url)),
  ...readdirSync(new URL("../src/", import.meta.url)).filter(name => name.endsWith(".js"))
    .map(name => fileURLToPath(new URL(`../src/${name}`, import.meta.url)))];
const mf = new Miniflare(convertV4MiniflareOptions({modules: paths.map(path=>({type:'ESModule',path})),modulesRoot:root,
 compatibilityDate:'2026-10-03',bindings:{ROOM_LOCAL_COORDINATION:'true',SYNC_MIN_PROTOCOL:'3',AUTH_TOKEN_SECRET:'runtime-only-token',ROOM_HMAC_SECRET:'runtime-only-room'},
 durableObjects:Object.fromEntries(Object.entries({SYNC_ADMISSION:'SyncAdmission',AUTH_NONCE:'AuthNonce',PARTY_COORDINATION:'PartyCoordination',SYNC_ROOM:'SyncRoom'}).map(([k,className])=>[k,{className,useSQLite:true}]))}));
const pause=ms=>new Promise(resolve=>setTimeout(resolve,ms)),sockets=[];
try {
  const modernHello=(v,resumeRunId=null)=>({version:1,action:'hello',capabilities:['run-reconciliation-v1','critter-completion-v1'],visitId:v,resumeRunId,ticketed:true,display:true,leader:true,present:[],locked:{}});
  const wire=(peer,sequence,kind,payload)=>peer.ws.send(JSON.stringify({sequence,kind,payload:JSON.stringify(payload)}));
  const completion={version:1,rows:Array.from({length:37},()=>[7,256,256])};
  const routeUuid='eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee';
  const routeSession=await (await mf.dispatchFetch('https://local.test/v1/auth/uuid/session',{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify({uuid:routeUuid})})).json();
  assert.ok(routeSession.token);
  const routed=await mf.dispatchFetch('https://local.test/v1/sync',{headers:{upgrade:'websocket',authorization:'Bearer '+routeSession.token,
    'x-safariutils-sync-protocol':'3','x-safariutils-player':routeUuid,'x-safariutils-roster':routeUuid,'x-safariutils-lobby':'mini999Release'}});
  assert.equal(routed.status,101);const routePeer={ws:routed.webSocket,frames:[]};routePeer.ws.accept();sockets.push(routePeer.ws);
  routePeer.ws.addEventListener('message',e=>routePeer.frames.push(JSON.parse(e.data)));await pause(100);
  assert.ok(routePeer.frames.some(f=>f.type==='welcome'));assert.ok(!routePeer.frames.some(f=>f.type==='sparklings'),'modern upgrade must withhold legacy replay');
  wire(routePeer,1,'H',modernHello(crypto.randomUUID()));await pause(150);
  assert.ok(routePeer.frames.some(f=>f.type==='replay-complete'),'actual API route must negotiate modern replay');
  assert.ok(routePeer.frames.find(f=>f.type==='welcome').features.includes('efficient-transport-v1'));
  const transportRun=routePeer.frames.find(f=>f.type==='reconcile' && f.runId).runId;
  const transportVisit=routePeer.frames.find(f=>f.type==='reconcile' && f.runId).visitId;
  routePeer.ws.send(JSON.stringify({type:'batch',frames:[{sequence:2,kind:'N',payload:'3'},
    {sequence:3,kind:'C',payload:JSON.stringify({version:1,runId:transportRun,visitId:transportVisit,rows:Array.from({length:37},()=>[7,256,256])})}]}));
  await pause(100);
  routePeer.ws.send(JSON.stringify({type:'renew',token:'early-renew-no-write'}));await pause(100);
  assert.ok(routePeer.frames.some(f=>f.type==='renewed'),'early renewal acknowledged without reopening');
  routePeer.ws.send(JSON.stringify({sequence:4,kind:'F',payload:JSON.stringify({version:1,runId:transportRun,visitId:transportVisit,revision:3})}));
  await pause(100);assert.ok(!routePeer.frames.some(f=>f.type==='completion-resync'));
  const newRoster=[routeUuid,'7'.repeat(32)].sort();
  routePeer.ws.send(JSON.stringify({sequence:5,kind:'S',payload:'3,0,2,0'}));
  await pause(100);
  const guestUuid='7'.repeat(32);
  const guestToken=await (await mf.dispatchFetch('https://local.test/v1/auth/uuid/session',{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify({uuid:guestUuid})})).json();
  const guestResponse=await mf.dispatchFetch('https://local.test/v1/sync',{headers:{upgrade:'websocket',authorization:'Bearer '+guestToken.token,'x-safariutils-sync-protocol':'3','x-safariutils-player':guestUuid,'x-safariutils-roster':newRoster.join(','),'x-safariutils-lobby':'mini999Release'}});
  assert.equal(guestResponse.status,101);const oldGuest={ws:guestResponse.webSocket,frames:[]};oldGuest.ws.accept();sockets.push(oldGuest.ws);
  oldGuest.ws.addEventListener('message',e=>oldGuest.frames.push(JSON.parse(e.data)));
  wire(oldGuest,1,'H',modernHello(crypto.randomUUID()));await pause(250);
  const guestRun=oldGuest.frames.find(f=>f.type==='replay-complete')?.runId;
  assert.ok(guestRun && guestRun!==transportRun);
  routePeer.ws.send(JSON.stringify({type:'expand',visitId:transportVisit,runId:transportRun,connectionId:routePeer.frames.find(f=>f.type==='welcome').connectionId,roster:newRoster}));
  await pause(200);
  const expandedWelcome=routePeer.frames.filter(f=>f.type==='welcome').at(-1);
  assert.equal(expandedWelcome.roster.length,2);
  wire(routePeer,6,'H',modernHello(transportVisit,transportRun));await pause(250);
  assert.equal(routePeer.frames.filter(f=>f.type==='replay-complete').at(-1).connectionId,expandedWelcome.connectionId);
  assert.equal(routePeer.frames.filter(f=>f.type==='sparklings').at(-1).payload,'3,0,2,0');
  assert.equal(oldGuest.frames.filter(f=>f.type==='sparklings').at(-1)?.payload,'3,0,2,0');
  assert.equal(oldGuest.frames.filter(f=>f.type==='sparklings').at(-1)?.runId,guestRun);
  // The client can lose the admission reply and reconnect using its original singleton run.
  routePeer.ws.close();await pause(2200);
  const retryResponse=await mf.dispatchFetch('https://local.test/v1/sync',{headers:{upgrade:'websocket',authorization:'Bearer '+routeSession.token,
    'x-safariutils-sync-protocol':'3','x-safariutils-player':routeUuid,'x-safariutils-roster':newRoster.join(','),'x-safariutils-lobby':'mini999Release'}});
  assert.equal(retryResponse.status,101);
  const retry={ws:retryResponse.webSocket,frames:[]};retry.ws.accept();sockets.push(retry.ws);
  retry.ws.addEventListener('message',e=>retry.frames.push(JSON.parse(e.data)));
  wire(retry,1,'H',modernHello(transportVisit,transportRun));await pause(200);
  assert.equal(retry.frames.find(f=>f.type==='replay-complete')?.runId,transportRun);
  retry.ws.send(JSON.stringify({sequence:2,kind:'S',payload:'7,0,6,0'}));
  wire(retry,3,'C',{...completion,runId:transportRun,visitId:transportVisit});
  await pause(150);
  assert.equal(oldGuest.frames.filter(f=>f.type==='sparklings').at(-1).payload,'7,0,6,0');
  assert.equal(JSON.parse(oldGuest.frames.filter(f=>f.kind==='C').at(-1).payload).runId,guestRun);
  wire(oldGuest,2,'C',{...completion,runId:guestRun,visitId:oldGuest.frames.find(f=>f.type==='reconcile').visitId});
  await pause(100);
  const back=retry.frames.filter(f=>f.kind==='C').at(-1);
  assert.equal(back.runId,transportRun);assert.equal(JSON.parse(back.payload).runId,transportRun);
  console.log('EFFICIENT_TRANSPORT_RUNTIME_OK: negotiated batch, completion baseline and in-place lease response');
  console.log('RUN_SYNC_API_ROUTE_OK: session, upgrade header forwarding and negotiated replay through production entrypoint');
}finally{for(const socket of sockets) try{socket.close()}catch{};await mf.dispose()}
