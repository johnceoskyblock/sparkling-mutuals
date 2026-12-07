import test from 'node:test';
import assert from 'node:assert/strict';
import {DatabaseSync} from 'node:sqlite';
import {CounterReservations} from '../src/counter-reservations.js';
test('Finder quotas reserve before use, survive cache loss conservatively and reset on boundaries',()=>{
 const db=new DatabaseSync(':memory:');db.exec('CREATE TABLE finder_budgets(id TEXT PRIMARY KEY,expires INTEGER,count INTEGER)');let updates=0;
 const sql={exec(q,...args){if(q.startsWith('INSERT'))updates++;const rows=db.prepare(q).all(...args);return {toArray:()=>rows}}};
 try{
  const c=new CounterReservations(sql);for(let n=0;n<100;n++)assert.equal(c.take('ip',1000,60000,1000),true);
  assert.equal(updates,7);assert.equal(db.prepare('SELECT count FROM finder_budgets').get().count,112);
  const d=new CounterReservations(sql);let accepted=0;while(d.take('ip',1000,60000,1000))accepted++;
  assert.equal(accepted,888);assert.equal(new CounterReservations(sql).take('ip',1000,60000,1000),false);
  assert.equal(d.take('ip',1000,60000,60000),true);
  sql.exec('INSERT INTO finder_budgets VALUES(?,?,?)','legacy:120000',120000,89);
  assert.equal(d.take('legacy',90,60000,60000),true);assert.equal(d.take('legacy',90,60000,60000),false);
 }finally{db.close()}
});
test('bounded reservation cache never restores already charged allowance on eviction',()=>{
 const db=new DatabaseSync(':memory:');db.exec('CREATE TABLE finder_budgets(id TEXT PRIMARY KEY,expires INTEGER,count INTEGER)');
 const sql={exec(q,...args){const rows=db.prepare(q).all(...args);return {toArray:()=>rows}}};
 try{const c=new CounterReservations(sql);assert.equal(c.take('first',90,60000,1000),true);
  for(let n=0;n<4096;n++)assert.equal(c.take('other'+n,90,60000,1000),true);
  assert.equal(c.slots.size,4096);assert.equal(c.take('first',90,60000,1000),true);
  assert.equal(db.prepare('SELECT count FROM finder_budgets WHERE id=?').get('first:60000').count,22);
 }finally{db.close()}
});
