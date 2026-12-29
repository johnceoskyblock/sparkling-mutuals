import test from 'node:test';
import assert from 'node:assert/strict';
import {DatabaseSync} from 'node:sqlite';
import {PartyFinder} from '../src/finder.js';
const a='a'.repeat(32),b='b'.repeat(32);
test('unchanged heartbeat persists TTL without version/broadcast churn; no-op saves write nothing',async()=>{
 const db=new DatabaseSync(':memory:');let writes=0,alarm=null;const pending=[],messages=[];
 const sql={exec(q,...args){if(q.startsWith('INSERT INTO finder_state'))writes++;const rows=db.prepare(q).all(...args);return {toArray:()=>rows}}};
 const ws={readyState:1,deserializeAttachment:()=>({self:b,expires:9999999}),send:text=>messages.push(JSON.parse(text)),close(){this.readyState=3}};
 const ctx={storage:{sql,getAlarm:async()=>alarm,setAlarm:async n=>{alarm=n},deleteAlarm:async()=>{alarm=null}},getWebSockets:()=>[ws],waitUntil:p=>pending.push(p)};
 const original=Date.now;let now=1000;Date.now=()=>now;
 try{
  const f=new PartyFinder(ctx,{}),draft={mode:'unique',hotspot:true,members:[a],minimumSafariLevel:50,requiredGear:['eagle_pet']};
  f.store.publish(a,'Host',draft,now);f.save();const version=f.version;assert.equal(messages.length,1);assert.equal(writes,1);
  now=31000;f.store.publish(a,'Host',draft,now);f.save();assert.equal(f.version,version);assert.equal(messages.length,1);assert.equal(writes,2);
  assert.equal(JSON.parse(db.prepare('SELECT value FROM finder_state').get().value).listings[0].updated,now);
  f.store.cancel(a,'absent');f.save();assert.equal(writes,2);assert.equal(messages.length,1);
  const restored=new PartyFinder(ctx,{});assert.equal(restored.store.listings[0].updated,31000);assert.equal(restored.version,version);
  now=32000;f.store.publish(a,'Host',{...draft,minimumSafariLevel:51},now);f.save();assert.equal(f.version,version+1);assert.equal(messages.length,2);
  assert.ok(messages.at(-1).capabilities.includes('finder-snapshot-events-v1'));
  const c='c'.repeat(32);f.store.publish(c,'Other',{...draft,members:[c]},now);f.save();
  const multiVersion=f.version,multiMessages=messages.length;
  now=33000;f.store.publish(a,'Host',{...draft,minimumSafariLevel:51},now);f.save();
  assert.equal(f.version,multiVersion,'heartbeat reordering of multiple hosts is not a content edit');
  assert.equal(messages.length,multiMessages);
  await Promise.all(pending);
 }finally{Date.now=original;db.close()}
});
test('expiry alarm publishes reservation/listing removal without HTTP polling and after restoration',async()=>{
 const db=new DatabaseSync(':memory:');let alarm=null,now=1000;const pending=[],messages=[];
 const sql={exec(q,...args){const rows=db.prepare(q).all(...args);return {toArray:()=>rows}}};
 const ws={readyState:1,deserializeAttachment:()=>({self:b,expires:9999999}),send:text=>messages.push(JSON.parse(text)),close(){this.readyState=3}};
 const ctx={storage:{sql,getAlarm:async()=>alarm,setAlarm:async n=>{alarm=n},deleteAlarm:async()=>{alarm=null}},getWebSockets:()=>[ws],waitUntil:p=>pending.push(p)};
 const clock=Date.now;Date.now=()=>now;
 try{
  let f=new PartyFinder(ctx,{});f.store.publish(a,'Host',{mode:'unique',hotspot:false,members:[a]},now);f.store.join(b,'Guest',a,now);f.save();
  await Promise.all(pending);assert.equal(alarm,61000);const initial=f.version;
  f=new PartyFinder(ctx,{});now=61000;f.alarm();await Promise.all(pending);
  assert.equal(f.version,initial+1);assert.equal(messages.at(-1).requests.length,0);assert.equal(messages.at(-1).parties.length,1);assert.equal(alarm,121000);
  now=121000;f.alarm();await Promise.all(pending);assert.equal(messages.at(-1).parties.length,0);assert.equal(f.version,initial+2);
 }finally{Date.now=clock;db.close()}
});
