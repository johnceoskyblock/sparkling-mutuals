/** Persist quota before granting it; eviction may lose unused slots, never grant them twice. */
export class CounterReservations {
 private slots=new Map<string,{until:number;left:number}>();
 private cleanupAt=0;
 constructor(private sql:Pick<SqlStorage,'exec'>,private table='budgets'){
  if(!['budgets','finder_budgets'].includes(table))throw Error('Invalid counter table');
 }
 take(id:string,limit:number,window:number,now:number):boolean{
  const expires=Math.floor(now/window)*window+window,key=id+':'+expires;
  const saved=this.slots.get(key);
  if(saved&&now<saved.until){if(saved.left>0){saved.left--;return true;}if(saved.left<0)return false;}
  if(now>=this.cleanupAt){
   this.sql.exec(`DELETE FROM ${this.table} WHERE id IN (SELECT id FROM ${this.table} WHERE expires<=? LIMIT 128)`,now);
   this.cleanupAt=now+60000;
  }
  const count=this.sql.exec<{count:number}>(`SELECT count FROM ${this.table} WHERE id=?`,key).toArray()[0]?.count??0;
  if(this.slots.size>=4096){for(const [k,v] of this.slots)if(v.until<=now)this.slots.delete(k);if(this.slots.size>=4096)this.slots.delete(this.slots.keys().next().value!);}
  if(count>=limit){this.slots.set(key,{until:expires,left:-1});return false;}
  const reserved=Math.min(16,Math.max(1,Math.floor(limit/8)),limit-count);
  this.sql.exec(`INSERT INTO ${this.table}(id,expires,count) VALUES(?,?,?) ON CONFLICT(id) DO UPDATE SET count=excluded.count`,key,expires,count+reserved);
  this.slots.set(key,{until:expires,left:reserved-1});return true;
 }
}
