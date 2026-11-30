import test from 'node:test';
import assert from 'node:assert/strict';
import {completionPayload,packRows,unpackRows,completionEnvelope,reconcileRun,expansionSource,freshDisconnectedVisit,confirmedExpansionJoin,staleExpansionTarget,RUN_FEATURE,COMPLETION_FEATURE} from '../src/run-sync.js';
import {newRun,updateRun,advance} from '../src/hotspot-state.js';
import {SyncRoom} from '../src/sync-room.js';
const run=crypto.randomUUID(),visit=crypto.randomUUID(),actor='1'.repeat(32),friend='2'.repeat(32);
const rows=()=>Array.from({length:37},()=>[0,0,0]);
const hello=(v=visit)=>({version:1,action:'hello',capabilities:[RUN_FEATURE,COMPLETION_FEATURE],visitId:v,resumeRunId:null,ticketed:true,display:true,leader:true,present:[],locked:{}});
test('complete replacement rows validate bounds, run identity and compact attachment roundtrip',()=>{
 const r=rows();r[14]=[7,256,256];
 assert.deepEqual(unpackRows(packRows(r)),r);
 const good={version:1,runId:run,visitId:visit,rows:r};assert.ok(completionPayload(JSON.stringify(good)));
 for(const bad of [{...good,runId:'old'},{...good,rows:r.slice(1)},{...good,rows:[...r.slice(1),[8,0,0]]},{...good,rows:[...r.slice(1),[0,1.5,0]]}])assert.equal(completionPayload(JSON.stringify(bad)),null);
 const state={run,visit,seq:2,at:1000,rows:packRows(r)};
 assert.equal(completionEnvelope(state,'tag',2000).ageMillis,1000);
 assert.equal(completionEnvelope(state,'tag',46000),null);
 assert.equal(completionEnvelope(state,'tag',999),null);
});
test('resume requires known visit; ambiguous reused lobby cannot restore locks',()=>{
 const r=newRun(run,'room',[actor,friend],0);let h=hello();
 assert.equal(reconcileRun(r,actor,h,0).status,'new');
 updateRun(r,actor,h,{id:'old',expires:10000},0);
 assert.equal(reconcileRun(r,actor,{...h,resumeRunId:run},100).status,'resumed');
 assert.equal(reconcileRun(r,friend,hello(crypto.randomUUID()),100).status,'joined');
 assert.equal(reconcileRun(r,actor,hello(crypto.randomUUID()),100).status,'pending');
 updateRun(r,actor,{action:'close'},{id:'old'},200);
 assert.equal(reconcileRun(r,friend,hello(crypto.randomUUID()),300).status,'pending');
 assert.equal(reconcileRun(r,actor,{...h,resumeRunId:crypto.randomUUID()},300).status,'pending');
});
test('no admission from tab attendance or missing ticket field',()=>{
 const r=newRun(run,'room',[actor,friend],0);
 updateRun(r,actor,{...hello(),ticketed:undefined,present:[friend]},{id:'a',expires:100000},0);
 updateRun(r,actor,{action:'report',player:friend,biome:'ICY'},{id:'a'},100);
 advance(r,{},30100);assert.equal(r.assignments[actor],undefined);assert.equal(r.assignments[friend],'ICY');
});
function fixture() {
 const storage=new Map();
 const sockets=[];
 const state={getWebSockets:()=>sockets,waitUntil:p=>p,storage:{list:async({prefix})=>new Map([...storage].filter(([k])=>k.startsWith(prefix))),put:async(k,v)=>storage.set(k,v),get:async()=>undefined}};
 const room=new SyncRoom(state,{});
 function peer(id) {
  const socket={attachment:{self:id,rawSelf:id,rawRoster:[actor,friend],group:'g',roomKey:'r',modern:true,completion:true,runId:run,visitId:visit,replayReady:true,connectionId:crypto.randomUUID(),lease:{expiresAt:Date.now()+600000},latest:{},lastSequence:0},sent:[],
  deserializeAttachment(){return structuredClone(this.attachment);},serializeAttachment(v){this.attachment=structuredClone(v);},send(text){this.sent.push(JSON.parse(text));},close(){}};
  sockets.push(socket);return socket;
 }
 return {room,peer,storage};
}
test('C corrects lower values and rejects stale runs/sequences without forwarding to legacy clients',async()=>{
 const {room,peer}=fixture();const a=peer(actor),b=peer(friend),legacy=peer('legacy');legacy.attachment.modern=false;legacy.attachment.completion=false;
 const send=(seq,r,id=run)=>room.webSocketMessage(a,JSON.stringify({sequence:seq,kind:'C',payload:JSON.stringify({version:1,runId:id,visitId:visit,rows:r})}));
 let r=rows();r[14]=[7,5,4];await send(1,r);await send(2,rows());await send(1,r);await send(3,r,crypto.randomUUID());
 assert.equal(b.sent.length,2);assert.equal(legacy.sent.length,0);
 assert.deepEqual(JSON.parse(b.sent.at(-1).payload).rows[14],[0,0,0]);
 assert.equal(a.attachment.completionState.seq,2);
});
test('replay boundary precedes buffered live updates and retains original C age',async()=>{
 const {room,peer}=fixture();const a=peer(actor),b=peer(friend);a.attachment.replayReady=false;
 b.attachment.completionState={run,visit,seq:1,at:Date.now()-5000,rows:packRows(rows())};
 room.deliver(a,{type:'state',runId:run,kind:'U',sequence:2,payload:'1,0,0,0,-1,0'});
 await room.replay(a,{run,assignments:{}},{status:'joined',runId:run});
 assert.equal(a.sent[0].type,'reconcile');
 const end=a.sent.findIndex(v=>v.type==='replay-complete');
 assert.ok(a.sent.findIndex(v=>v.kind==='C')<end);
 assert.ok(a.sent.find(v=>v.kind==='C').ageMillis>=5000);
 assert.ok(a.sent.findIndex(v=>v.kind==='U')>end);
 assert.equal(a.attachment.replayReady,true);
});

test('roster expansion requires the exact prior visit and run in the same room',()=>{
 const r=newRun(run,'same-room',[actor],0);updateRun(r,actor,hello(),{id:'a',expires:10000},0);
 const group={runs:{'same-room':r}};
 const load=key=>key==='g:'+actor?group:null;
 const h={...hello(),resumeRunId:run};
 assert.equal(expansionSource([actor,friend],actor,'same-room',h,load,10),r);
 for(const bad of [{...h,visitId:crypto.randomUUID()},{...h,resumeRunId:crypto.randomUUID()}])assert.equal(expansionSource([actor,friend],actor,'same-room',bad,load,10),null);
 assert.equal(expansionSource([actor,friend],actor,'other-room',h,load,10),null);
 r.ended=true;assert.equal(expansionSource([actor,friend],actor,'same-room',h,load,10),null);
});

test('fresh disconnected visits reset stale epochs without resetting reconnects or live runs',()=>{
 const r=newRun(run,'room',[actor,friend],0);updateRun(r,actor,hello(),{id:'old',expires:10000},0);
 const next=hello(crypto.randomUUID());
 assert.ok(!freshDisconnectedVisit(r,actor,next,100));
 updateRun(r,actor,{action:'close'},{id:'old'},100);
 assert.ok(freshDisconnectedVisit(r,actor,next,200));
 assert.ok(!freshDisconnectedVisit(r,actor,hello(),200));
 assert.ok(!freshDisconnectedVisit(r,actor,{...next,resumeRunId:run},200));
 const target=newRun(crypto.randomUUID(),'room',[actor,friend],300);
 updateRun(target,friend,{action:'hello',ticketed:false},{id:'peer',expires:10000},300);
 assert.ok(confirmedExpansionJoin(target,r,actor,next,400));
 target.created=-1;assert.ok(!confirmedExpansionJoin(target,r,actor,next,400));
 target.created=300;target.visits={[actor]:visit};assert.ok(!confirmedExpansionJoin(target,r,actor,next,400));
});

test('reused party epoch yields to verified newer host only without live modern continuity',()=>{
 const old=newRun(run,'room',[actor,friend],0);updateRun(old,actor,hello(),{id:'old',expires:10000},0);
 updateRun(old,actor,{action:'close'},{id:'old'},10);
 const h=hello(crypto.randomUUID()),fresh=newRun(crypto.randomUUID(),'room',[actor],100);
 updateRun(fresh,actor,h,{id:'fresh',expires:10000},100);
 updateRun(old,friend,{action:'hello',ticketed:false},{id:'legacy',expires:10000},200);
 assert.ok(staleExpansionTarget(old,fresh,actor,h,300));
 old.visits[friend]=crypto.randomUUID();assert.ok(!staleExpansionTarget(old,fresh,actor,h,300));
 delete old.visits[friend];assert.ok(!staleExpansionTarget(old,fresh,actor,hello(),300));
 fresh.created=-1;assert.ok(!staleExpansionTarget(old,fresh,actor,h,300));
});


test('close waits for in-flight admission, including before the first checkpoint',async()=>{
 const {room,peer}=fixture(),a=peer(actor);delete a.attachment.runId;delete a.attachment.coordinationHello;
 let release,entered;const gate=new Promise(r=>release=r),started=new Promise(r=>entered=r),calls=[],tasks=[];
 room.state.waitUntil=p=>tasks.push(p);
 room.env.PARTY_COORDINATION={idFromName:()=>'',get:()=>({fetch:async(url,options)=>{
   const request=JSON.parse(options.body);calls.push(request.message.action);
   if(request.message.action==='hello'){entered();await gate;return Response.json({run,reconciliation:{status:'new',runId:run}});}
   return Response.json({ignored:true});
 }})};
 const work=room.webSocketMessage(a,JSON.stringify({sequence:1,kind:'H',payload:JSON.stringify(hello())}));
 await started;room.terminate(a,1000,'closed');release();await work;await Promise.all(tasks);
 assert.deepEqual(calls,['hello','close']);assert.equal(a.attachment.closed,true);
 assert.ok(!a.sent.some(v=>v.type==='replay-complete'));
});

test('pending recovery removes only absent connection IDs and keeps delayed current-visit reports',async()=>{
 const {room,peer}=fixture(),a=peer(actor),b=peer(friend);delete a.attachment.runId;a.attachment.replayReady=false;
 const calls=[];
 a.attachment.pendingReports={[actor]:{at:Date.now()-120000,message:{version:1,action:'report',visitId:visit,runId:null,player:actor,biome:'ICY'}}};
 room.env.PARTY_COORDINATION={idFromName:()=>'',get:()=>({fetch:async(url,options)=>{
   const input=JSON.parse(options.body);calls.push(input);
   if(calls.length===1)return Response.json({reconciliation:{status:'pending',runId:null},connections:['orphan',b.attachment.connectionId]});
   if(input.message.action==='report')return Response.json({ignored:true});
   return Response.json({run,assignments:{},reconciliation:{status:'new',runId:run}});
 }})};
 await room.coordinate(a.deserializeAttachment(),hello(),a);
 assert.deepEqual(calls[1].disconnectedConnections,['orphan']);
 assert.equal(calls[2].message.action,'report');assert.equal(calls[2].message.runId,run);
 assert.ok(a.sent.some(v=>v.type==='replay-complete'));
});


test('room cooldown respects current capacity but recovers from the previous allocation',async()=>{
 const {WRITE_ALLOCATIONS}=await import('../src/usage-budget.js');
 const until=Date.now()+60000;
 for(const [saved,blocked] of [[until,false],[{until,limit:20000},false],[{until,policy:3},true]]) {
  const room=new SyncRoom({storage:{get:async()=>saved}},{});
  await room.loadCoordinationCooldown();assert.equal(room.coordinationRetryAt>0,blocked);
 }
});


test('accepted hotspot retries avoid coordinator calls but changed reports and eviction revalidate',async()=>{
 const {room,peer}=fixture();const a=peer(actor);let calls=0;
 room.env.PARTY_COORDINATION={idFromName:x=>x,get:()=>({fetch:async()=>{calls++;return Response.json({run,assignments:{},revision:1});}})};
 const report=(biome='FOREST')=>({version:1,action:'report',player:actor,biome,runId:run,visitId:visit});
 await room.coordinate(a.deserializeAttachment(),report(),a);
 for(let n=0;n<20;n++)await room.coordinate(a.deserializeAttachment(),report(),a);
 assert.equal(calls,1);assert.ok(a.sent.every(x=>x.type==='hotspots'));
 await room.coordinate(a.deserializeAttachment(),report('ICY'),a);assert.equal(calls,2);
 room.hotspotDeliveries=new WeakMap();
 await room.coordinate(a.deserializeAttachment(),report('ICY'),a);assert.equal(calls,3);
 a.attachment.visitId=crypto.randomUUID();
 await room.coordinate(a.deserializeAttachment(),report('ICY'),a);assert.equal(calls,4);
});
test('ignored reports are never cached as accepted',async()=>{
 const {room,peer}=fixture();const a=peer(actor);let calls=0;
 room.env.PARTY_COORDINATION={idFromName:x=>x,get:()=>({fetch:async()=>{calls++;return Response.json({ignored:true});}})};
 for(let n=0;n<3;n++)await room.coordinate(a.deserializeAttachment(),{action:'report',player:actor,biome:'ICY'},a);
 assert.equal(calls,3);assert.equal(a.attachment.acceptedReports,undefined);
});
test('close checkpoints omit empty state and unchanged writes without dropping caught evidence',async()=>{
 const {room}=fixture();const records=new Map();let writes=0,reads=0;
 room.state.storage.transaction=fn=>fn(room.state.storage);
 room.state.storage.get=async k=>{reads++;return structuredClone(records.get(k));};
 room.state.storage.put=async(k,v)=>{writes++;records.set(k,structuredClone(v));};
 await room.saveCheckpoint('key',{sender:actor,at:100,sparkling:'0,0,0,0',latest:{}});
 assert.equal(writes,0);assert.equal(reads,0);
 const state={sender:actor,at:100,sparkling:'1,0,1,0',latest:{}};
 await room.saveCheckpoint('key',structuredClone(state));
 await room.saveCheckpoint('key',{...state,at:101});assert.equal(writes,1);
 await room.saveCheckpoint('key',{...state,at:102,sparkling:'1,0,0,0'});
 assert.equal(records.get('room').senders[actor].sparkling,'1,0,1,0');assert.equal(writes,1);
 await room.saveCheckpoint('key',{...state,at:400000});assert.equal(writes,2);
 await room.saveCheckpoint('key',{...state,at:200,sparkling:'3,0,3,0'});
 assert.equal(records.get('room').senders[actor].at,400000);assert.equal(records.get('room').senders[actor].sparkling,'3,0,3,0');
 const before=writes;await Promise.all([room.saveCheckpoint('key',{...state,at:900000}),room.saveCheckpoint('key',{...state,sender:'other',at:900001})]);
 assert.equal(writes,before+1);assert.equal(Object.keys(records.get('room').senders).length,2);
});

test('reconnect replay unions different caught species across a shared departure checkpoint',async()=>{
 const {room,peer}=fixture(),key='r:'+run+':';
 const data=new Map();
 room.state.storage.transaction=fn=>fn({get:k=>data.get(k),put:(k,v)=>data.set(k,v)});
 room.state.storage.list=async()=>data;
 await Promise.all([room.saveCheckpoint(key+actor,{sender:actor,at:1,sparkling:'1,0,1,0',latest:{}}),
   room.saveCheckpoint(key+friend,{sender:friend,at:2,sparkling:'2,0,2,0',latest:{}})]);
 const guest=peer('3'.repeat(32));
 await room.replay(guest,{run},{status:'joined',runId:run});
 assert.equal(guest.sent.find(frame=>frame.type==='sparklings').payload,'3,0,3,0');
});

test('party-wide accepted reports suppress duplicate central calls from other reporters',async()=>{
 const {room,peer}=fixture(),a=peer(actor),b=peer(friend);let calls=0;
 room.env.PARTY_COORDINATION={idFromName:x=>x,get:()=>({fetch:async()=>{calls++;return Response.json({run,assignments:{},revision:1,reports:{[actor]:'FOREST'}});}})};
 const message={version:1,action:'report',player:actor,biome:'FOREST',runId:run,visitId:visit};
 await room.coordinate(a.deserializeAttachment(),message,a);
 for(let n=0;n<10;n++)await room.coordinate(b.deserializeAttachment(),message,b);
 assert.equal(calls,1);assert.equal(b.sent.at(-1).payload.reports[actor],'FOREST');
 await room.coordinate(b.deserializeAttachment(),{...message,biome:'ICY'},b);assert.equal(calls,2);
});
test('unchanged hellos reuse the admitted lease but ticket changes still reconcile immediately',async()=>{
 const {room,peer}=fixture(),a=peer(actor);let calls=0;
 room.env.PARTY_COORDINATION={idFromName:x=>x,get:()=>({fetch:async()=>{calls++;return Response.json({run,assignments:{},revision:1});}})};
 await room.coordinate(a.deserializeAttachment(),hello(),a);
 a.attachment.coordinationHello.at=Date.now()-300000;
 await room.coordinate(a.deserializeAttachment(),hello(),a);assert.equal(calls,1);
 await room.coordinate(a.deserializeAttachment(),{...hello(),ticketed:false},a);assert.equal(calls,2);
});
test('successful leave avoids redundant close RPC while reconnect hello restores close tracking',async()=>{
 const {room,peer}=fixture(),a=peer(actor);let calls=[];
 room.env.PARTY_COORDINATION={idFromName:x=>x,get:()=>({fetch:async(url,opts)=>{calls.push(JSON.parse(opts.body).message.action);return Response.json({run,assignments:{},revision:1});}})};
 await room.coordinate(a.deserializeAttachment(),{action:'leave'},a);
 await room.coordinate(a.deserializeAttachment(),{action:'close'});
 assert.deepEqual(calls,['leave']);
 await room.coordinate(a.deserializeAttachment(),hello(),a);
 await room.coordinate(a.deserializeAttachment(),{action:'close'});
 assert.deepEqual(calls,['leave','hello','close']);
});
