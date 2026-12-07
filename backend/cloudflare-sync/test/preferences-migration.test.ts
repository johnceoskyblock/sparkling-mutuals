import {it,expect,afterEach} from 'vitest';
import {env,reset,runInDurableObject} from 'cloudflare:test';
import type {Env} from '../src/index';
import {migratePreferences} from '../src/preferences-migration';
const a='1'.repeat(32),b='2'.repeat(32),c='3'.repeat(32),d='4'.repeat(32);
const ranking=['HAUNTED','FOREST','CAVERN','ICY'];
afterEach(()=>reset());
function stub(){const ns=(env as unknown as Env).COORDINATOR;return ns.get(ns.idFromName('coordinator-v1'));}
function legacy(state:DurableObjectState){state.storage.sql.exec('DROP TABLE hotspot_preferences');state.storage.sql.exec('CREATE TABLE hotspot_preferences (id TEXT PRIMARY KEY, updated INTEGER NOT NULL, value TEXT NOT NULL)');}
it('preserves valid rankings scopes timestamps and original invalid rows through repeated startup',async()=>{
 await runInDurableObject(stub(),(_instance:any,state)=>{
  legacy(state);const sql=state.storage.sql;
  for(const [roster,player]of [[[a,b],a],[[a,b],b],[[c,d],c]] as const)
   sql.exec('INSERT INTO hotspot_preferences VALUES(?,?,?)',roster.join(',')+':'+player,123456,JSON.stringify(ranking));
  sql.exec('INSERT INTO hotspot_preferences VALUES(?,?,?)','broken',123456,'not-json');
  sql.exec('INSERT INTO hotspot_preferences VALUES(?,?,?)',[a,b].join(',')+':'+c,123456,JSON.stringify(ranking));
  migratePreferences(state.storage);
  const expected=[{roster:[a,b].join(','),player:a,updated:123456,ranking:JSON.stringify(ranking)},
   {roster:[a,b].join(','),player:b,updated:123456,ranking:JSON.stringify(ranking)},
   {roster:[c,d].join(','),player:c,updated:123456,ranking:JSON.stringify(ranking)}];
  const read=()=>sql.exec('SELECT * FROM hotspot_preferences ORDER BY roster,player').toArray();
  expect(read()).toEqual(expected);expect(sql.exec('SELECT * FROM hotspot_preferences_legacy_v1').toArray()).toHaveLength(5);
  migratePreferences(state.storage);expect(read()).toEqual(expected);
 });
});
it('database insertion failure rolls back rename creation and conversion together',async()=>{
 await runInDurableObject(stub(),(_instance:any,state)=>{
  legacy(state);const sql=state.storage.sql;
  sql.exec('INSERT INTO hotspot_preferences VALUES(?,?,?)',[a,b].join(',')+':'+a,123456,JSON.stringify(ranking));
  const injected={transactionSync:(fn:()=>unknown)=>state.storage.transactionSync(fn),sql:{exec:(query:string,...args:any[])=>{
   if(query.startsWith('INSERT INTO hotspot_preferences('))throw new Error('injected write failure');
   return sql.exec(query,...args);
  }}} as any;
  expect(()=>migratePreferences(injected)).toThrow('injected write failure');
  expect(sql.exec<{name:string}>('PRAGMA table_info(hotspot_preferences)').toArray().map(r=>r.name)).toEqual(['id','updated','value']);
  expect(sql.exec('SELECT * FROM hotspot_preferences').toArray()).toHaveLength(1);
  expect(sql.exec("SELECT name FROM sqlite_master WHERE name='hotspot_preferences_legacy_v1'").toArray()).toHaveLength(0);
 });
});
it('unknown schema is rejected without replacing the original table',async()=>{
 await runInDurableObject(stub(),(_instance:any,state)=>{
  state.storage.sql.exec('DROP TABLE hotspot_preferences');state.storage.sql.exec('CREATE TABLE hotspot_preferences (custom TEXT)');
  state.storage.sql.exec("INSERT INTO hotspot_preferences VALUES('keep')");
  expect(()=>migratePreferences(state.storage)).toThrow('Unsupported hotspot preference schema');
  expect(state.storage.sql.exec('SELECT custom FROM hotspot_preferences').toArray()).toEqual([{custom:'keep'}]);
 });
});
