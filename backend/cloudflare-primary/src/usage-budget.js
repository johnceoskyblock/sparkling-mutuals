import { diagnostic } from './diagnostics.js';

// Approximate per-resident-object telemetry, never an allowance or account total.
// Eviction starts a new sample; UTC midnight resets the sample's day.
export const WRITE_ALLOCATIONS = Object.freeze({cache:Infinity, coordination:Infinity, market:Infinity, admission:Infinity});
export const utcReset = now => (Math.floor(now / 86400000) + 1) * 86400000;
export class WriteUsage {
  constructor(storage, component) {
    this.sql=storage.sql; this.component=component; this.limit=Infinity;
    this.lastLog=Date.now(); this.sample={day:Math.floor(Date.now()/86400000),used:0};
  }
  current(now=Date.now()) {
    const day=Math.floor(now/86400000);
    if(this.sample.day!==day)this.sample={day,used:0};
    return {...this.sample};
  }
  require() { return this.current(); }
  charge(rows) {
    if(!Number.isFinite(rows) || rows<=0)return;
    this.current(); this.sample.used=Math.min(Number.MAX_SAFE_INTEGER,this.sample.used+rows);
    const now=Date.now();
    if(now-this.lastLog>=60000) {
      this.lastLog=now;
      diagnostic('storage-usage',{stage:this.component,count:this.sample.used,result:'sampled'});
    }
  }
  exec(query,...args) {
    const cursor=this.sql.exec(query,...args);
    if(!/^\s*(INSERT|UPDATE|DELETE|REPLACE)\b/i.test(query))return cursor;
    // Drain RETURNING cursors before reading runtime row counts; preserve the cursor API.
    const rows=cursor.toArray(); this.charge(cursor.rowsWritten);
    return {toArray:()=>rows,one:()=>{if(rows.length!==1)throw Error('Expected one row');return rows[0];},
      rowsWritten:cursor.rowsWritten,rowsRead:cursor.rowsRead,[Symbol.iterator]:()=>rows[Symbol.iterator]()};
  }
}
export function budgetState(state, component) {
  if(!state.storage.sql || !state.storage.transactionSync)return {state,usage:null};
  const raw=state.storage,usage=new WriteUsage(raw,component);
  const storage=new Proxy(raw,{get(target,key){
    if(key==='sql')return {exec:(...args)=>usage.exec(...args)};
    if(key==='put')return async (key,value)=>{
      const result=await target.put(key,value);
      usage.charge(typeof key==='string'?1:Object.keys(key).length); return result;
    };
    if(key==='delete')return async key=>{
      const result=await target.delete(key);
      usage.charge(typeof result==='number'?result:result?1:0); return result;
    };
    if(key==='setAlarm')return async at=>{
      if(await target.getAlarm()===Number(at))return;
      const result=await target.setAlarm(at); usage.charge(1); return result;
    };
    if(key==='transaction')return fn=>target.transaction(()=>fn(storage));
    const value=Reflect.get(target,key,target);return typeof value==='function'?value.bind(target):value;
  }});
  return {usage,state:new Proxy(state,{get(target,key){if(key==='storage')return storage;
    const value=Reflect.get(target,key,target);return typeof value==='function'?value.bind(target):value;}})};
}
