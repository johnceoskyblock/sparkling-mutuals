import {it,expect,afterEach} from 'vitest';
import {env,SELF,reset,runInDurableObject} from 'cloudflare:test';
import {CounterReservations} from '../src/counter-reservations';
import {scheduleAlarm} from '../src/alarm';
afterEach(()=>reset());
it('alarm writes occur only for changed deadlines and clear only an existing alarm',async()=>{
 let current:number|null=null,writes=0,deletes=0;
 const storage={getAlarm:async()=>current,setAlarm:async(n:number|Date)=>{writes++;current=Number(n)},deleteAlarm:async()=>{deletes++;current=null}};
 await scheduleAlarm(storage,Infinity);expect(deletes).toBe(0);
 for(let n=0;n<10;n++)await scheduleAlarm(storage,10000);expect(writes).toBe(1);
 await scheduleAlarm(storage,5000);expect(writes).toBe(2);expect(current).toBe(5000);
 current=null;await scheduleAlarm(storage,5000);expect(writes).toBe(3);
 await scheduleAlarm(storage,Infinity);await scheduleAlarm(storage,Infinity);expect(deletes).toBe(1);
});
it('concurrent route traffic cannot exceed its unchanged per-account allowance',async()=>{
 const self='a'.repeat(32),r=await SELF.fetch('https://backup.test/v1/auth/uuid/session',{method:'POST',body:JSON.stringify({uuid:self})});
 const {token}=await r.json() as any;
 const responses=await Promise.all(Array.from({length:125},()=>SELF.fetch('https://backup.test/v1/route',{method:'POST',headers:{Authorization:'Bearer '+token},body:JSON.stringify({version:1,lobby:'m777',self,roster:[self,'b'.repeat(32)],nonce:self,unusableMs:30000,action:'check'})})));
 expect(responses.filter(r=>r.status===200)).toHaveLength(120);expect(responses.filter(r=>r.status===429)).toHaveLength(5);
});
it('counter reservations amortize writes, preserve existing limits and cannot regrant after eviction',async()=>{
 const ns=(env as any).COORDINATOR,stub=ns.get(ns.idFromName('coordinator-v1'));
 await runInDurableObject(stub,(_instance,state)=>{
  const sql=state.storage.sql;let writes=0;
  const measured={exec(q:string,...args:any[]){const c=sql.exec(q,...args);const rows=c.toArray();writes+=c.rowsWritten;return {toArray:()=>rows}}} as any;
  const counters=new CounterReservations(measured);
  for(let i=0;i<100;i++)expect(counters.take('audit',1000,60000,1000)).toBe(true);
  expect(writes).toBeLessThanOrEqual(16);expect(sql.exec<{count:number}>('SELECT count FROM budgets WHERE id=?','audit:60000').one().count).toBe(112);
  sql.exec('INSERT INTO budgets VALUES(?,?,?)','old:60000',60000,7);
  const fresh=new CounterReservations(measured);
  for(let i=0;i<3;i++)expect(fresh.take('old',10,60000,1000)).toBe(true);
  expect(fresh.take('old',10,60000,1000)).toBe(false);
  expect(new CounterReservations(measured).take('old',10,60000,1000)).toBe(false);
  expect(fresh.take('old',10,60000,60000)).toBe(true);
 });
});
