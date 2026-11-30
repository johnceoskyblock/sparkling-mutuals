import test from 'node:test';
import assert from 'node:assert/strict';
import {DatabaseSync} from 'node:sqlite';
import {ReservedAdmission} from '../src/reserved-admission.js';
import {WRITE_ALLOCATIONS} from '../src/usage-budget.js';
import {PartyCoordination} from '../src/party-coordination.js';

function storageFixture() {
  const data=new Map(); let writes=0;
  const storage={get:async key=>structuredClone(data.get(key)),
    put:async(key,value)=>{writes++;data.set(key,structuredClone(value));},
    transaction:async action=>action(storage)};
  return {storage,data,writes:()=>writes};
}
test('admission preserves exact warm limits, concurrent requests and zero-write denials',async()=>{
  const f=storageFixture(), guard=new ReservedAdmission(f.storage), budget={minute:1200,day:50000};
  const results=await Promise.all(Array.from({length:1300},()=>guard.take('data',budget,1000)));
  assert.equal(results.filter(r=>!r.retry).length,1200);
  assert.equal(f.writes(),150,'1200 admissions use 150 row writes rather than 2400');
  const before=f.writes();
  for(let n=0;n<100;n++) assert.ok((await guard.take('data',budget,2000)).retry);
  assert.equal(f.writes(),before);
  assert.equal((await guard.take('data',budget,61000)).retry,0);
});
test('eviction cannot replenish reserved allowance or lose daily exhaustion',async()=>{
  const f=storageFixture(), budget={minute:1200,day:35};
  assert.equal((await new ReservedAdmission(f.storage).take('data',budget,1)).retry,0);
  assert.equal((await new ReservedAdmission(f.storage).take('data',budget,2)).retry,0);
  const restored=new ReservedAdmission(f.storage);
  for(let n=0;n<3;n++) assert.equal((await restored.take('data',budget,3+n)).retry,0);
  assert.equal((await restored.take('data',budget,10)).reason,'day-budget');
  assert.equal((await new ReservedAdmission(f.storage).take('data',budget,61000)).reason,'day-budget');
  assert.equal((await restored.take('data',budget,86400002)).retry,0);
});
test('failed durable reservations do not grant an in-memory allowance',async()=>{
  const f=storageFixture(); f.storage.put=async()=>{throw Error('quota');};
  const guard=new ReservedAdmission(f.storage);
  await assert.rejects(guard.take('data',{minute:100,day:100},1),/quota/);
  assert.equal(guard.reservations.size,0);
});
test('party heartbeats avoid writes; liveness, changed settings and reconnect remain durable',async()=>{
  const db=new DatabaseSync(':memory:'), kv=new Map(); let rows=0, pointers=0, alarm=null;
  const sql={exec(query,...args){
    if(query.includes('CREATE TABLE')) {db.exec(query);return {toArray:()=>[]};}
    const before=db.prepare("SELECT total_changes() AS n").get().n;
    const result=db.prepare(query).all(...args);
    if(query.startsWith('INSERT INTO party_groups')) rows++;
    return {toArray:()=>result,rowsWritten:db.prepare("SELECT total_changes() AS n").get().n-before};
  }};
  const state={blockConcurrencyWhile:fn=>fn(),storage:{sql,
    transactionSync:fn=>fn(),
    get:async key=>Array.isArray(key)?new Map(key.filter(k=>kv.has(k)).map(k=>[k,kv.get(k)])):kv.get(key),
    put:async (values,value)=>{for(const [k,v] of typeof values==='string'?[[values,value]]:Object.entries(values)) {
      if(k.startsWith('m:')) pointers++;kv.set(k,structuredClone(v));}},
    transaction:async fn=>fn(state.storage),
    getAlarm:async()=>alarm,setAlarm:async value=>{alarm=value;},deleteAlarm:async()=>{alarm=null;}}};
  const clock=Date.now;let now=1000000;Date.now=()=>now;
  try {
    const roster=['a','b','c','d'].map(v=>v.repeat(32));
    let coordinator=new PartyCoordination(state,{});
    const request=i=>({roster,actor:roster[i],room:'r'.repeat(32),connection:{id:String(i),expires:2000000},
      message:{version:1,action:'hello',display:true,ticketed:false,leader:i===0,present:roster,locked:{}}});
    const send=async value=>(await coordinator.fetch(new Request('https://test',{method:'POST',body:JSON.stringify(value)}))).json();
    for(let i=0;i<4;i++) await send(request(i));
    assert.equal(pointers,4,'same lease/membership is not rewritten by every member');
    const initialRows=rows;
    for(let tick=1;tick<=36;tick++) {now=1000000+tick*15000;for(let i=0;i<4;i++) await send(request(i));}
    assert.equal(rows-initialRows,1,'four clients over nine minutes require one liveness write, not 144');
    assert.equal(pointers,4);
    const changed=request(0);changed.message.ticketed=true;
    const response=await send(changed);assert.equal(rows,initialRows+2);
    coordinator=new PartyCoordination(state,{});
    assert.equal((await send(changed)).run,response.run,'restart retains current visit');
    assert.equal(rows,initialRows+2,'restart does not force unchanged writes');
    changed.connection={id:'renewed',expires:now+600000};
    await send(changed);assert.equal(rows,initialRows+3);assert.equal(pointers,8);
    await coordinator.alarm();assert.ok(alarm<86400000,'normal cleanup remains scheduled');
    assert.equal(db.prepare("SELECT name FROM sqlite_master WHERE name='service_write_usage'").all().length,0);
  } finally {Date.now=clock;db.close();}
});

 test('daily reservations expire at UTC midnight and preserve legacy usage',async()=>{
  const f=storageFixture(), end=86400000, budget={minute:1000,day:100};
  const guard=new ReservedAdmission(f.storage);
  await guard.take('utc',budget,end-1000);
  assert.equal(f.data.get('utc-day').until,end);
  await guard.take('utc',budget,end+1);
  assert.equal(f.data.get('utc-day').until,2*end);
  f.data.set('legacy-day',{until:3*end,count:100});
  const blocked=await guard.take('legacy',budget,end+2);
  assert.equal(blocked.reason,'day-budget');
  assert.ok(blocked.retry<=86400);
  assert.equal(f.data.get('legacy-day').until,2*end);
  assert.equal((await new ReservedAdmission(f.storage).take('legacy',budget,2*end+1)).retry,0);
 });
