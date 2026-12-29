import {hotspotPreference,identity} from './protocol';
const CREATE='CREATE TABLE hotspot_preferences (roster TEXT NOT NULL, player TEXT NOT NULL, updated INTEGER NOT NULL, ranking TEXT NOT NULL, PRIMARY KEY(roster,player))';
/** Preserve the deployed v1 table verbatim; convert only validated rows, atomically. */
export function migratePreferences(storage:Pick<DurableObjectStorage,'sql'|'transactionSync'>){
 storage.transactionSync(()=>{
  const sql=storage.sql;
  const columns=sql.exec<{name:string}>('PRAGMA table_info(hotspot_preferences)').toArray().map(c=>c.name).sort().join(',');
  if(!columns){sql.exec(CREATE);return;}
  if(columns==='player,ranking,roster,updated')return;
  if(columns!=='id,updated,value')throw new Error('Unsupported hotspot preference schema');
  // A retained archive also provides recovery for invalid entries without risking their deletion.
  sql.exec('ALTER TABLE hotspot_preferences RENAME TO hotspot_preferences_legacy_v1');
  sql.exec(CREATE);
  const rows=sql.exec<{id:string;updated:number;value:string}>('SELECT id,updated,value FROM hotspot_preferences_legacy_v1 ORDER BY updated DESC,id LIMIT 1024').toArray();
  for(const row of rows){
   let parsed:{roster:string;player:string;ranking:string}|null=null;
   try{
    const parts=row.id.split(':');if(parts.length!==2)continue;
    const scope=identity('migration',parts[1],parts[0].split(','));
    if(scope.roster.join(',')!==parts[0]||!Number.isSafeInteger(row.updated)||row.updated<0)continue;
    const ranking=hotspotPreference(JSON.parse(row.value));if(!ranking)continue;
    parsed={roster:parts[0],player:scope.self,ranking:JSON.stringify(ranking)};
   }catch{continue;}
   // Database errors must abort the transaction, rather than silently lose a valid preference.
   sql.exec('INSERT INTO hotspot_preferences(roster,player,updated,ranking) VALUES(?,?,?,?)',parsed.roster,parsed.player,row.updated,parsed.ranking);
  }
 });
}
