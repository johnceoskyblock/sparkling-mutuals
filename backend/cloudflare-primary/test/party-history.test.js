import test from 'node:test';
import assert from 'node:assert/strict';
import {DatabaseSync} from 'node:sqlite';
import {PartyCoordination} from '../src/party-coordination.js';
function fixture() {
 const db=new DatabaseSync(':memory:'),kv=new Map();let alarm=null;
 const sql={exec(query,...args){if(!args.length && query.includes('CREATE TABLE')){db.exec(query);return {toArray:()=>[]}};
   const before=db.prepare('SELECT total_changes() AS n').get().n,rows=db.prepare(query).all(...args);
   return {toArray:()=>rows,rowsWritten:db.prepare('SELECT total_changes() AS n').get().n-before};}};
 const state={blockConcurrencyWhile:fn=>fn(),waitUntil:()=>{},storage:{sql,transactionSync:fn=>fn(),
  get:async key=>Array.isArray(key)?new Map(key.filter(k=>kv.has(k)).map(k=>[k,structuredClone(kv.get(k))])):structuredClone(kv.get(key)),
  put:async(k,v)=>{for(const [key,value] of typeof k==='string'?[[k,v]]:Object.entries(k))kv.set(key,structuredClone(value));},
  delete:async key=>kv.delete(key),getAlarm:async()=>alarm,setAlarm:async v=>{alarm=v},deleteAlarm:async()=>{alarm=null}}};
 return {state,db};
}
const send=(authority,value,path='/update')=>authority.fetch(new Request('https://internal'+path,{method:'POST',body:JSON.stringify(value)}));

test('announcer survives room-local restart and next lobby; older selections cannot overwrite it',async()=>{
 const centralState=fixture(),first=fixture(),second=fixture(),originalNow=Date.now;let now=originalNow();Date.now=()=>now;
 try {
  const central=new PartyCoordination(centralState.state,{});
  const env={PARTY_COORDINATION:{idFromName:x=>x,get:()=>({fetch:(url,options)=>central.fetch(new Request(url,options))})}};
  const roster=['a','b'].map(v=>v.repeat(32)),room='r'.repeat(32),local=new PartyCoordination(first.state,env,()=>{});
  const request=(i,which=room)=>({roster,actor:roster[i],room:which,connection:{id:String(i),expires:now+600000},
   message:{version:1,action:'hello',display:false,ticketed:true,canAnnounce:true,leader:i===1,present:[],locked:{}}});
  await send(local,request(0));await send(local,request(1));
  for(let i=0;i<2;i++)await send(local,{...request(i),message:{version:1,action:'report',player:roster[i],biome:i?'ICY':'FOREST'}});
  now+=2000;const elected=await (await send(local,request(0))).json();assert.equal(elected.announcer,roster[1]);
  const restarted=new PartyCoordination(first.state,env,()=>{});assert.equal((await (await send(restarted,request(0))).json()).announcer,roster[1]);
  const next=new PartyCoordination(second.state,env,()=>{});await send(next,request(0,'s'.repeat(32)));
  assert.equal(next.load('g:'+roster.join(':')).runs['s'.repeat(32)].previousAnnouncer,roster[1]);
  const group=central.load('g:'+roster.join(':'));
  const stale=await send(central,{...request(0),epoch:group.epoch,announcer:roster[0],selectedAt:now-1},'/announcer');assert.equal(stale.status,200);
  assert.equal(central.load('g:'+roster.join(':')).previousAnnouncer,roster[1]);
 }finally{Date.now=originalNow;for(const f of [centralState,first,second])f.db.close();}
});
test('room-local live coordination uses two shared calls for a four-player allocation; retry never double-counts fairness',async()=>{
 const centralState=fixture(),localState=fixture();
 try {
  const central=new PartyCoordination(centralState.state,{}),calls=[];
  const env={PARTY_COORDINATION:{idFromName:x=>x,get:()=>({fetch:async(url,options)=>{calls.push({path:new URL(url).pathname,input:JSON.parse(options.body)});return central.fetch(new Request(url,options));}})}};
  let local=new PartyCoordination(localState.state,env,()=>{});
  const roster=['a','b','c','d'].map(c=>c.repeat(32)),visits=roster.map(()=>crypto.randomUUID());
  const request=i=>({roster,actor:roster[i],room:'r'.repeat(32),connection:{id:'connection'+i,expires:Date.now()+600000},
    message:{version:1,action:'hello',display:true,leader:i===0,present:roster,locked:{},ticketed:true,
      visitId:visits[i],resumeRunId:null,capabilities:['run-reconciliation-v1']}});
  let result;
  for(let i=0;i<4;i++)result=await (await send(local,request(i))).json();
  const run=result.run;
  const save=local.save.bind(local);let writes=0;
  local.save=(...args)=>{writes++;return save(...args);};
  const report=(player,i)=>send(local,{...request(i),message:{version:1,action:'report',player,biome:'FOREST',visitId:visits[i],runId:run}});
  local.save=()=>{throw Error('injected group write failure');};
  const failed=await Promise.allSettled(roster.map(report));
  assert.ok(failed.every(r=>r.status==='rejected' && r.reason.message==='injected group write failure'));
  local.save=(...args)=>{writes++;return save(...args);};
  const reports=await Promise.all(roster.map(async(player,i)=>(await report(player,i)).json()));
  assert.equal(writes,1,'overlapping reports share one durable group write');
  assert.deepEqual(reports.map(r=>r.revision),reports.map((_,i)=>reports[0].revision+i));
  result=reports.at(-1);
  assert.equal(Object.keys(result.assignments).length,4);assert.equal(calls.length,3);
  assert.deepEqual(calls.map(c=>c.path),['/history','/allocate','/allocate']);
  const commit=calls[1];const repeated=await (await send(central,commit.input,commit.path)).json();
  assert.deepEqual(repeated.assignments,result.assignments);assert.deepEqual(repeated.wins,result.fairness);
  assert.equal(Object.values(repeated.wins).reduce((a,b)=>a+b,0),1);
  local=new PartyCoordination(localState.state,env,()=>{});
  const resumed=await (await send(local,{...request(0),message:{...request(0).message,resumeRunId:run}})).json();
  assert.deepEqual(resumed.assignments,result.assignments);assert.equal(calls.length,3,'hibernation/reconnect uses persisted local run');
  for(let i=0;i<4;i++){
    const left=await (await send(local,{...request(i),message:{version:1,action:'leave',visitId:visits[i],runId:run,visitEnded:true}})).json();
    assert.equal(left.visitEnded===true,i===3,'only the final confirmed departure ends replay');
  }
  assert.equal(calls.length,3,'leaves are local');
  console.log('COORDINATION_RECOVERY_OK: injected write failure, grouped retry and durable fairness');
 } finally {centralState.db.close();localState.db.close();}
});
test('existing coordinator run transfers idempotently without losing progress or replaying it into a later visit',async()=>{
 const f=fixture();try {
  const authority=new PartyCoordination(f.state,{}),actor='a'.repeat(32),visit=crypto.randomUUID();
  const input={roster:[actor],actor,room:'m'.repeat(32),connection:{id:'old',expires:Date.now()+600000},
    message:{version:1,action:'hello',display:true,leader:true,present:[actor],locked:{},ticketed:true,
    visitId:visit,resumeRunId:null,capabilities:['run-reconciliation-v1']}};
  const old=await (await send(authority,input)).json();
  const transfer={...input,admissionId:visit};
  const first=await (await send(authority,transfer,'/history')).json();
  const retry=await (await send(authority,transfer,'/history')).json();
  assert.equal(first.previous.id,old.run);assert.deepEqual(retry.previous,first.previous);
  const next=await (await send(authority,{...transfer,admissionId:crypto.randomUUID()},'/history')).json();
  assert.equal(next.previous,null);
 } finally {f.db.close();}
});

test("legacy no-run groups receive an expiry once and release only their own membership",async()=>{
 const f=fixture(),actor='a'.repeat(32),key='g:'+actor;
 const group={epoch:"old",roster:[actor],touched:1,runs:{},wins:{}};
 f.db.exec("CREATE TABLE party_groups(key TEXT PRIMARY KEY,payload TEXT NOT NULL,touched INTEGER NOT NULL,due INTEGER)");
 f.db.prepare("INSERT INTO party_groups VALUES(?,?,1,NULL)").run(key,JSON.stringify(group));
 f.state.storage.put("m:"+actor,{epoch:"new"});
 const authority=new PartyCoordination(f.state,{});
 assert.equal(f.db.prepare("SELECT due FROM party_groups").get().due,30*86400000+2);
 await authority.alarm();
 assert.equal(authority.load(key),null);
 assert.equal((await f.state.storage.get("m:"+actor)).epoch,"new");
 f.db.close();
});
