import {advance,validPreference} from './hotspot-state.js';
// Called only through the internal Durable Object binding, never by public clients.
export async function historyRequest(authority,input,path) {
  const {roster,actor,room,connection}=input;
  if(!Array.isArray(roster) || !roster.length || roster.length>4 || new Set(roster).size!==roster.length
      || !roster.includes(actor) || !roster.every(v=>/^[0-9a-f]{32}$/.test(v))
      || typeof room!=='string' || !/^[A-Za-z0-9_-]{32,128}$/.test(room)
      || !Number.isSafeInteger(connection?.expires))return new Response(null,{status:400});
  let result;
  await authority.state.blockConcurrencyWhile(async()=>{
    const now=Date.now(),key='g:'+[...roster].sort().join(':');
    if(path==='/preference' && !validPreference(input.order)) {
      const row=authority.sql.exec("SELECT json_extract(payload,'$.preferences') AS orders FROM party_groups WHERE key=?",key).toArray()[0];
      const orders=row?.orders ? JSON.parse(row.orders) : {};
      result=input.readRoster===true ? {orders} : {order:orders[actor]};return;
    }
    let group=authority.load(key);
    if(path==='/announcer') {
      if(!group || group.epoch!==input.epoch || !(input.announcer===null || roster.includes(input.announcer))
          || !Number.isSafeInteger(input.selectedAt) || input.selectedAt>now){result={status:400};return;}
      if(input.selectedAt >= (group.announcerSelectedAt ?? 0) && input.announcer!==null) {
        group.previousAnnouncer=input.announcer;group.announcerSelectedAt=input.selectedAt;
        group.touched=now;authority.save(key,group,now);await authority.arm();
      }
      result={ok:true};return;
    }
    if(!group) {
      if(!authority.reserveGroup())return;
      group={roster,epoch:crypto.randomUUID(),wins:{},runs:{},touched:now};
    }
    if(path==='/preference') {
      result={order:input.order};
      if(group.preferences?.[actor]?.join()===input.order.join())return;
      (group.preferences ??= {})[actor]=input.order;
      group.touched=now;authority.save(key,group,now);await authority.arm();return;
    }
    group.receipts ??= {}; group.transfers ??= {};
    for(const [key,value] of Object.entries(group.transfers))if(now-value.at>2700000)delete group.transfers[key];
    for(const [key,value] of Object.entries(group.receipts))if(now-value.at>2700000)delete group.receipts[key];
    if(path==='/history') {
      const pointers=await authority.state.storage.get(roster.map(id=>'m:'+id));
      // Each member points to a stable group epoch. One group watermark covers all
      // members, including after a restart; legacy pointers still carry their own expiry.
      const previousGroups=new Map();
      for(const pointer of pointers.values()) {
        if(pointer.epoch===group.epoch)continue;
        let expiry=pointer.expires ?? 0;
        if(pointer.groupKey) {
          if(!previousGroups.has(pointer.groupKey))previousGroups.set(pointer.groupKey,authority.load(pointer.groupKey));
          const prior=previousGroups.get(pointer.groupKey);
          if(prior?.epoch===pointer.epoch)expiry=Math.max(expiry,prior.membershipExpires ?? 0);
        }
        if(expiry>=connection.expires && !(pointer.groupKey && pointer.groupKey===input.sourceKey && previousGroups.get(pointer.groupKey)?.epoch===pointer.epoch)){result={status:409};return;}
      }
      if(roster.some(id=>pointers.get('m:'+id) && pointers.get('m:'+id).epoch!==group.epoch)) {
        group.epoch=crypto.randomUUID();group.wins={};group.receipts={};group.membershipExpires=0;delete group.previousAnnouncer;delete group.announcerSelectedAt;
      }
      const updates={};
      group.membershipExpires=Math.max(connection.expires,group.membershipExpires ?? 0,...[...pointers.values()].map(p=>p.expires ?? 0));
      for(const id of roster) {
        const old=pointers.get('m:'+id);
        if(old?.epoch!==group.epoch || old.groupKey!==key)
          updates['m:'+id]={epoch:group.epoch,groupKey:key,expires:group.membershipExpires};
      }
      if(Object.keys(updates).length)await authority.state.storage.put(updates);
      // Transfer the last deployed coordinator's state once; stop its allocation alarms.
      const prior=group.transfers[room];
      const previous=prior?.admissionId===input.admissionId ? prior.previous : group.runs[room] ?? null;
      if(previous) {
        if(!prior && Object.keys(group.transfers).length>=32){result={status:503};return;}
        group.transfers[room]={at:now,admissionId:input.admissionId,previous};
      }
      delete group.runs[room];
      result={wins:group.wins,epoch:group.epoch,previous,previousAnnouncer:group.previousAnnouncer ?? null};
    } else {
      const run=input.run;
      if(!run || run.room!==room || !Array.isArray(run.roster) || [...run.roster].sort().join()!==[...roster].sort().join()
          || typeof run.id!=='string' || !Number.isSafeInteger(input.stage) || input.stage<0 || input.stage>3
          || Object.keys(run.assignments??{}).length!==input.stage){result={status:400};return;}
      const receiptKey=run.id+':'+input.stage;
      const receipt=group.receipts[receiptKey];
      if(receipt){result={...receipt.result,wins:group.wins};return;}
      if(Object.keys(group.receipts).length>=128){result={status:503};return;}
      advance(run,group.wins,now);
      result={wins:group.wins,assignments:run.assignments,assignedAt:run.assignedAt,
        initialDone:run.initialDone,lateAt:run.lateAt,displayed:run.displayed,notificationReady:run.notificationReady};
      group.receipts[receiptKey]={at:now,result:structuredClone(result)};
    }
    group.touched=now;authority.save(key,group,now);await authority.arm();
  });
  return result?.status ? new Response(null,{status:result.status}) : result ? Response.json(result) : new Response(null,{status:503});
}
