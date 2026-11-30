import test from 'node:test';
import assert from 'node:assert/strict';
import {DatabaseSync} from 'node:sqlite';
import {WriteUsage,WRITE_ALLOCATIONS,budgetState} from '../src/usage-budget.js';
function fixture(){
 const db=new DatabaseSync(':memory:');
 const sql={exec(q,...args){
  if(q.startsWith('CREATE')){db.exec(q);return {toArray:()=>[],rowsWritten:0};}
  const before=db.prepare('SELECT total_changes() AS n').get().n;
  const rows=db.prepare(q).all(...args);
  const count=db.prepare('SELECT total_changes() AS n').get().n-before;
  return {toArray:()=>rows,rowsWritten:count};
 }};
 const data=new Map();const storage={sql,transactionSync(fn){db.exec('SAVEPOINT test');try{const r=fn();db.exec('RELEASE test');return r;}catch(e){db.exec('ROLLBACK TO test');db.exec('RELEASE test');throw e;}},
 get:async key=>Array.isArray(key)?new Map(key.filter(k=>data.has(k)).map(k=>[k,data.get(k)])):data.get(key),
 put:async(key,value)=>{for(const [k,v] of typeof key==='string'?[[key,value]]:Object.entries(key))data.set(k,v);},
 delete:async key=>Array.isArray(key)?key.filter(k=>data.delete(k)).length:data.delete(key)};
 return {db,storage,data};
}

test('usage sampling creates no ledger and adds no SQL reads or writes',()=>{
 const {db,storage}=fixture();try{
  let calls=0;const raw=storage.sql.exec;storage.sql.exec=(...args)=>{calls++;return raw(...args);};
  const usage=new WriteUsage(storage,'cache');assert.equal(calls,0);
  usage.exec('CREATE TABLE example(id INTEGER PRIMARY KEY,value INTEGER)');
  usage.exec('INSERT INTO example VALUES(1,1)');assert.equal(calls,2);assert.equal(usage.current().used,1);
  for(let n=0;n<100;n++)usage.require(100000);
  assert.equal(calls,2,'allowance checks perform no storage IO');
  assert.equal(db.prepare('SELECT total_changes() AS n').get().n,1);
  usage.exec('UPDATE example SET value=2 WHERE id=99');assert.equal(usage.current().used,1);
  assert.throws(()=>usage.exec('INSERT INTO example VALUES(1,2)'));assert.equal(usage.current().used,1);
  assert.equal(new WriteUsage(storage,'cache').current().used,0,'eviction starts a new explicitly approximate sample');
 }finally{db.close();}
});
test('samples reset at UTC midnight and never gate production writes',()=>{
 const {db,storage}=fixture(),clock=Date.now;let now=86400000-1000;Date.now=()=>now;
 try{
  const usage=new WriteUsage(storage,'coordination');usage.charge(10000000);
  assert.equal(usage.current().used,10000000);usage.require(10000000);
  now=86400000;assert.equal(usage.current().used,0);
  assert.equal(Object.values(WRITE_ALLOCATIONS).every(v=>v===Infinity),true);
 }finally{Date.now=clock;db.close();}
});
test('KV accounting uses completed operations without pre-reading deletes or counting failures',async()=>{
 const {db,storage,data}=fixture();try{
  let reads=0;const get=storage.get;storage.get=async(...args)=>{reads++;return get(...args);};
  const {state,usage}=budgetState({storage},'market');
  await state.storage.put({one:1,two:2});assert.equal(usage.current().used,2);
  assert.equal(await state.storage.delete(['one','absent']),1);assert.equal(reads,0);assert.equal(usage.current().used,3);
  storage.put=async()=>{throw Error('quota');};
  await assert.rejects(state.storage.put('bad',3),/quota/);assert.equal(usage.current().used,3);
  assert.deepEqual([...data.keys()],['two']);
 }finally{db.close();}
});
