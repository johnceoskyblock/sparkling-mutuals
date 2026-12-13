import {BIOMES,Biome,biome,check,locks as parseLocks,object,uuid,integer,DEFAULT_HOTSPOT_PREFERENCE,hotspotPreference} from './protocol';
export function javaHash(s:string):number{let h=0;for(let i=0;i<s.length;i++)h=(Math.imul(h,31)+s.charCodeAt(i))|0;return h;}
const order=(a:string,b:string)=>javaHash(a)-javaHash(b)||a.localeCompare(b);
interface Hello {display:boolean;ticketed?:boolean;leader:boolean;present:string[];locked:Record<string,Biome>}
interface Member {present:boolean;ticketed:boolean;display:boolean;displayed:boolean;left:boolean;connected:boolean;assignmentClient?:boolean}
export interface Fairness {run:string;revision:number;counts:Record<string,number>}
export class Allocation {
 run=crypto.randomUUID();revision=0;locks:Record<string,Biome>={};fairness:Record<string,number>={};conflict=false;initialDone=false;due:number|null=null;
 reports:Record<string,Biome>={};firstReport:number|null=null;thirdReport:number|null=null;leader:string|null=null;
 members:Record<string,Member>={};assignedAt:Record<string,number>={};acknowledged:string[]=[];instructed:Record<string,Biome>={};seeded:Fairness|null=null;
 preferences:Record<string,Biome[]>={};grants:Record<string,Record<string,number>>={};
 backupWins:Record<string,number>={};
 announcerMode=false;announcerFrozen=false;announcer:string|null=null;previousAnnouncer:string|null=null;
 announcerClients:Record<string,boolean>={};
 announcerSelectedAt=0;announcerRecorded=false;
 constructor(public roster:string[],backupWins:Record<string,number>={}){this.backupWins={...backupWins};this.fairness={...backupWins};}
 static restore(value:unknown):Allocation{const v=value as Allocation;return Object.assign(new Allocation(v.roster),v);}
 toJSON(){return {...this};}
 setPreference(id:string,value:unknown){
  check(id,this.roster.includes(id));
  const order=hotspotPreference(value);
  if(order)this.preferences[id]=order;
  return order!==null;
 }
 noteAssignmentClient(id:string){
  check(id,this.roster.includes(id));
  const member=this.members[id]??={present:false,ticketed:false,display:false,displayed:false,left:false,connected:false};
  member.assignmentClient=true;
 }
 private claimRank(id:string,b:Biome){
  const member=this.members[id];
  if(!member?.assignmentClient&&!member?.connected)return BIOMES.length;
  return (this.preferences[id]??DEFAULT_HOTSPOT_PREFERENCE).indexOf(b);
 }
 importLocks(next:Record<string,Biome>){
  const values=parseLocks(next,this.roster);for(const [id,b] of Object.entries(values)){
   if((this.locks[id]&&this.locks[id]!==b)||Object.entries(this.locks).some(([other,v])=>other!==id&&v===b)){this.conflict=true;continue;}this.locks[id]=b;
  }
 }
 seed(next:Fairness){
  check(next,typeof next.run==='string'&&next.run.length<=128);integer(next.revision);Object.entries(next.counts).forEach(([id,n])=>{check(id,this.roster.includes(uuid(id)));integer(n,0,1000000);});
  const old=this.seeded;
  if(old&&old.run!==next.run){this.conflict=true;return;}
  if(old&&old.revision===next.revision&&this.roster.some(id=>(old.counts[id]??0)!==(next.counts[id]??0))){this.conflict=true;return;}
  if(old&&old.revision>=next.revision)return;
  // Reconciliation precedes any awarded wins; never add copies from different clients.
  if(this.initialDone){this.conflict=true;return;}this.seeded=structuredClone(next);this.fairness=Object.fromEntries(this.roster.map(id=>[id,(next.counts[id]??0)+(this.backupWins[id]??0)]));
 }
 hello(id:string,input:unknown,now:number){
  const h=object(input);check(h,typeof h.display==='boolean'&&typeof h.leader==='boolean'&&(h.ticketed===undefined||typeof h.ticketed==='boolean'));
  check(h,h.canAnnounce===undefined||typeof h.canAnnounce==='boolean');
  check(h,Array.isArray(h.present)&&h.present.length<=4);const present=(h.present as unknown[]).map(uuid);check(h,present.every(p=>this.roster.includes(p)));
  if(h.hotspotPreference!==undefined){check(h,Array.isArray(h.hotspotPreference)&&h.hotspotPreference.length===4&&new Set(h.hotspotPreference).size===4&&(h.hotspotPreference as unknown[]).every(v=>BIOMES.includes(v as Biome)));this.preferences??={};this.preferences[id]=h.hotspotPreference as Biome[];}
  if(h.startingItems!==undefined){const grants=object(h.startingItems);this.grants??={};this.grants[id]??={};for(const key of ['birdFood','shiningCoins'])if(grants[key]!==undefined)this.grants[id][key]=integer(grants[key],0,256);}
  this.importLocks(parseLocks(h.locked,this.roster));
  for(const p of [id,...present]){check(p,this.roster.includes(p));this.members[p]??={present:true,ticketed:!!this.reports[p],display:false,displayed:false,left:false,connected:false};if(!this.members[p].left)this.members[p].present=true;}
  const m=this.members[id];if(m.left)return;
  if(h.canAnnounce!==undefined){this.announcerMode=true;this.announcerClients[id]=h.canAnnounce as boolean;}
  else delete this.announcerClients[id];
  Object.assign(m,{connected:true,assignmentClient:true,display:h.display,ticketed:h.ticketed===true||!!this.reports[id]});if(m.display&&this.locks[id])m.displayed=true;
  if(h.leader)this.leader=id;else if(this.leader===id)this.leader=null;
  if(this.initialDone&&this.eligible().some(p=>!this.locks[p]))this.due??=now+250;
  this.schedule(now);this.revision++;
 }
 report(id:string,b:Biome,now:number){
  check(id,this.roster.includes(id));biome(b);this.reports[id]??=b;
  // An actual hotspot report proves ticket admission, but never physical attendance.
  const member=this.members[id];if(member&&!member.left)member.ticketed=true;
  if(this.initialDone&&this.eligible().some(p=>!this.locks[p]))this.due??=now+250;
  this.schedule(now);this.revision++;
 }
 private eligible(){return this.roster.filter(id=>this.members[id]?.present&&this.members[id].ticketed&&!this.members[id].left);}
 private schedule(now:number){
  if(this.initialDone)return;const eligible=this.eligible(),reported=eligible.filter(id=>this.reports[id]);
  if(reported.length)this.firstReport??=now;
  const expected=this.roster.filter(id=>!this.members[id]?.left);
  this.due=this.firstReport===null?null:
   expected.length>0&&expected.every(id=>reported.includes(id))?now:this.firstReport+30000;
 }
 allocate(now:number,ready=true):boolean{
  if(ready&&!this.conflict)this.electAnnouncer(now);
  if(!ready||this.conflict||this.due===null||now<this.due)return false;
  const pending=this.eligible().filter(id=>!this.locks[id]);const available=BIOMES.filter(b=>!Object.values(this.locks).includes(b));
  for(const b of available){const candidates=pending.filter(id=>this.reports[id]===b).sort((a,b)=>(this.fairness[a]??0)-(this.fairness[b]??0)||order(a,b));
   if(candidates.length){
    const min=this.fairness[candidates[0]]??0;const tied=candidates.filter(id=>(this.fairness[id]??0)===min);
    const clients=tied.filter(id=>(this.members[id]?.assignmentClient||this.members[id]?.connected)),contenders=clients.length?clients:tied;
    const key=b==='FOREST'?'birdFood':b==='HAUNTED'?'shiningCoins':null;
    const useGrant=clients.length>0&&key!==null&&clients.every(id=>this.grants?.[id]?.[key!]!==undefined);
    contenders.sort((a,c)=>(useGrant?this.grants[c][key!]-this.grants[a][key!]:0)||
     (clients.length?((this.preferences?.[a]??['ICY','FOREST','HAUNTED','CAVERN']).indexOf(b)-(this.preferences?.[c]??['ICY','FOREST','HAUNTED','CAVERN']).indexOf(b)):0)||(a===c?0:a>c?-1:1));
    const id=contenders[0];this.locks[id]=b;this.fairness[id]=(this.fairness[id]??0)+1;this.backupWins[id]=(this.backupWins[id]??0)+1;}}
  const rest=pending.filter(id=>!this.locks[id]).sort(order),free=BIOMES.filter(b=>!Object.values(this.locks).includes(b));
  rest.forEach((id,i)=>{if(free[i])this.locks[id]=free[i];});
  for(const id of pending)if(this.locks[id]){this.assignedAt[id]=now;if(this.members[id].display)this.members[id].displayed=true;}
  this.initialDone=true;this.due=null;this.revision++;return true;
 }
 private authority(){return this.announcerMode?(this.announcerFrozen?this.announcer:null):this.leader;}
 private activeAnnouncer(id:string){return this.members[id]?.connected&&!this.members[id].left&&
  (this.announcerClients[id]===undefined||this.announcerClients[id]===true&&this.members[id].present&&this.members[id].ticketed);}
 private electAnnouncer(now:number){
  if(!this.announcerMode||this.announcerFrozen||!Object.values(this.assignedAt).some(at=>now>=at+2000))return;
  const live=(id:string)=>this.members[id]?.connected&&!this.members[id].left;
  const candidates=this.eligible().filter(id=>live(id)&&this.announcerClients[id]===true).sort();
  const legacy=this.leader&&live(this.leader)&&this.announcerClients[this.leader]===undefined;
  this.announcer=legacy?this.leader:candidates.includes(this.previousAnnouncer!)?this.previousAnnouncer:
   candidates.includes(this.leader!)?this.leader:candidates[0]??null;
  this.announcerFrozen=true;this.announcerSelectedAt=now;this.revision++;
 }
 leave(id:string){if(this.members[id]){this.members[id].left=true;this.members[id].connected=false;}if(this.leader===id)this.leader=null;this.revision++;}
 disconnect(id:string){if(this.members[id])this.members[id].connected=false;if(this.leader===id)this.leader=null;this.revision++;}
 ack(sender:string,id:string){check(id,sender===this.authority()&&this.activeAnnouncer(sender)&&id.startsWith(this.run+':'));const player=id.slice(this.run.length+1);check(player,!!this.locks[player]);if(!this.acknowledged.includes(id))this.acknowledged.push(id);this.instructed[player]=this.locks[player];this.revision++;}
 snapshot(now:number,recipient:string,ready=true){
  const announcer=this.authority();
  const notifications=this.conflict||!ready||announcer!==recipient||!this.activeAnnouncer(recipient)?[]:Object.entries(this.locks).filter(([id])=>{
   const m=this.members[id];return m?.present&&m.ticketed&&!m.left&&!m.displayed&&!m.display&&now-(this.assignedAt[id]??now)>=2000&&!this.acknowledged.includes(`${this.run}:${id}`)&&this.instructed[id]!==this.locks[id];
  }).map(([player,b])=>({id:`${this.run}:${player}`,player,biome:b}));
  return {version:1,run:this.run,revision:this.revision,assignments:this.locks,fairness:this.fairness,leader:this.leader,announcer,notifications,conflict:this.conflict,initialDone:this.initialDone};
 }
}
