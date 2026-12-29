import {verifiedResume} from "./run-sync.js";
import { historyRequest } from "./party-history.js";
import { modernHello, reconcileRun, expansionSource, freshDisconnectedVisit, confirmedExpansionJoin, staleExpansionTarget } from "./run-sync.js";
import { budgetState } from './usage-budget.js';
import { diagnostic } from "./diagnostics.js";
import { advance, newRun, nextDeadline, snapshot, updateRun, validHotspotMessage } from "./hotspot-state.js";

const MAX_GROUPS = 4096;
const HISTORY_TTL = 30 * 86400000;
const RUN_TTL = 45 * 60000;
const LIVENESS_CHECKPOINT = 5 * 60000;
/** Bounded durable authority. Membership pointers invalidate history when a player changes groups. */
export class PartyCoordination {
  constructor(state, env, localPublisher = null) {
    this.localPublisher=localPublisher;
    this.alarmStorage=state.storage;
    const budgeted=budgetState(state, 'coordination'); state=budgeted.state; this.usage=budgeted.usage;
    this.state = state; this.env = env; this.sql = state.storage.sql;
    this.sql.exec(`CREATE TABLE IF NOT EXISTS party_groups (key TEXT PRIMARY KEY, payload TEXT NOT NULL, touched INTEGER NOT NULL, due INTEGER);
      DROP INDEX IF EXISTS party_touched;`);
    this.sql.exec(localPublisher ? "DROP INDEX IF EXISTS party_due" : "CREATE INDEX IF NOT EXISTS party_due ON party_groups(due)");
    this.sql.exec("CREATE TABLE IF NOT EXISTS party_schema(version INTEGER PRIMARY KEY)");
    if (!this.sql.exec("SELECT version FROM party_schema WHERE version=1").toArray().length) {
      state.storage.transactionSync(() => {
        this.sql.exec("UPDATE party_groups SET due=touched+? WHERE due IS NULL", HISTORY_TTL+1);
        this.sql.exec("INSERT INTO party_schema(version) VALUES(1)");
      });
    }
  }
  reserveGroup() {
    // Conservative lower bound. Failed creates and deletions are recovered by the next recount.
    if (!(this.freeGroups > 0))
      this.freeGroups = MAX_GROUPS-this.sql.exec("SELECT COUNT(*) AS count FROM party_groups").toArray()[0].count;
    if (this.freeGroups <= 0) return false;
    this.freeGroups--;
    return true;
  }
  load(key) { const row = this.sql.exec("SELECT payload FROM party_groups WHERE key=?",key).toArray()[0]; return row ? JSON.parse(row.payload) : null; }
  save(key,group,now) {
    const deadlines=Object.values(group.runs).flatMap(run=>[nextDeadline(run,now),run.touched+RUN_TTL+1]).concat(Number.isFinite(group.touched) ? [group.touched+HISTORY_TTL+1] : []).filter(v=>v!==null);
    const due=deadlines.length ? Math.min(...deadlines) : null;
    this.sql.exec(`INSERT INTO party_groups(key,payload,touched,due) VALUES(?,?,?,?)
      ON CONFLICT(key) DO UPDATE SET payload=excluded.payload,touched=excluded.touched,due=excluded.due`,key,JSON.stringify(group),group.touched,due);
  }
  async fetch(request) {
    const input = await request.json();
    const path=new URL(request.url).pathname;
    if(!this.localPublisher && ['/history','/allocate','/preference','/announcer'].includes(path))return historyRequest(this,input,path);
    // Collect overlapping room-local reports and departures behind one durable commit. Responses
    // are released only after the group's final revision and alarm are durable.
    if(this.localPublisher && ['report','leave','close'].includes(input.message?.action)) {
      return new Promise((resolve,reject)=>{
        (this.updateQueue ??= []).push({input,resolve,reject});
        if(this.updateQueue.length===1)setTimeout(()=>this.flushUpdates(),30);
        if(this.updateQueue.length>=16)this.flushUpdates();
      });
    }
    if(this.updateQueue?.length)await this.flushUpdates();
    return this.handleInput(input);
  }
  flushUpdates() {
    const entries=this.updateQueue;
    if(!entries?.length)return Promise.resolve();
    this.updateQueue=[];
    return this.state.blockConcurrencyWhile(async()=>{
      const dirty=new Map(), responses=[];
      for(const {input} of entries)responses.push(await this.handleInput(input,dirty));
      for(const [key,{group,now}] of dirty)this.save(key,group,now);
      if(dirty.size)await this.arm();
      if(Math.random()<1/64)diagnostic('batch-commit',{stage:'coordination',count:entries.length,groups:dirty.size});
      entries.forEach(({resolve},index)=>resolve(responses[index]));
    }).catch(error=>{diagnostic('batch-failed',{stage:'coordination',count:entries.length});for(const {reject} of entries)reject(error);});
  }
  async handleInput(input,dirty=null) {
    const { roster, actor, room, connection, message, disconnectedConnections } = input;
    if (!Array.isArray(roster) || roster.length < 1 || roster.length > 4 || !roster.includes(actor)
      || new Set(roster).size !== roster.length || !roster.every(v => /^[0-9a-f]{32}$/.test(v))
      || typeof room !== "string" || !/^[A-Za-z0-9_-]{32,128}$/.test(room)
      || typeof connection?.id !== "string" || !Number.isSafeInteger(connection.expires)) return new Response(null,{status:400});
    if (message?.action !== "close" && !validHotspotMessage(message, roster)) return new Response(null,{status:400});
    if (disconnectedConnections !== undefined && (!modernHello(message) || !Array.isArray(disconnectedConnections)
      || disconnectedConnections.length>4 || !disconnectedConnections.every(id=>typeof id==="string" && id.length<=128)))
      return new Response(null,{status:400});
    let pendingConnections=[];
    const key = "g:" + [...roster].sort().join(":");
    let reconciliation; let publication; let ignoredClose = false; let staleMembership = false; let limited;
    let membershipWrites = {};
    let retiredSource = null, wireRun = null, checkpointRun = null;
    const apply = async () => {
      const now = Date.now();
      let group = dirty?.has(key) ? structuredClone(dirty.get(key).group) : this.load(key);
      const persisted = group ? JSON.stringify(group) : null;
      if (!group && (message.action === "close" || message.action === "leave")) { ignoredClose = true; return; }
      if (!group) {
        if (!this.reserveGroup()) return;
        group = { roster, epoch: crypto.randomUUID(), wins: {}, runs: {}, touched: now };
      }
      for (const [id, run] of Object.entries(group.runs)) if (now - run.touched > RUN_TTL || run.ended && id !== room) delete group.runs[id];
      let run = group.runs[room];
      if(run && disconnectedConnections)for(const [member, transport] of Object.entries(run.connections))
        if(disconnectedConnections.includes(transport.id))delete run.connections[member];
      if (run && message.action === "hello" && (run.ended || freshDisconnectedVisit(run,actor,message,now))) { delete group.runs[room]; run = null; }
      if (!run && (message.action === "close" || message.action === "leave")) { ignoredClose = true; return; }
      if (!run && this.localPublisher && message.action!=='close' && message.action!=='leave') {
        const source=modernHello(message) && expansionSource(roster,actor,room,message,key=>this.load(key),now);
        const history=await this.history('/history',{roster,actor,room,connection,admissionId:message.visitId ?? connection.id,
          ...(source ? {sourceKey:'g:'+source.roster.slice().sort().join(':')} : {})});
        group.wins=history.wins;group.epoch=history.epoch;
        group.previousAnnouncer=history.previousAnnouncer ?? null;
        if(history.previous && now-history.previous.touched<=RUN_TTL && !history.previous.ended)run=group.runs[room]=history.previous;
      }
      if (!run) {
        if (Object.keys(group.runs).length >= 32) return;
        run = group.runs[room] = newRun(crypto.randomUUID(), room, roster, now);
        run.previousAnnouncer=group.previousAnnouncer ?? null;
      }
      if (modernHello(message)) {
        const prior = message.resumeRunId !== run.id ? expansionSource(roster,actor,room,message,key=>this.load(key),now) : null;
        if(prior && (!Object.keys(run.participants).length || staleExpansionTarget(run,prior,actor,message,now))) {
          run=group.runs[room]={...structuredClone(prior),roster:[...roster]};
        }
        // A matching saved visit proves this is a roster expansion, not a reused lobby.
        const handshake=prior && run.id!==message.resumeRunId ? {...message,resumeRunId:null} : message;
        reconciliation = confirmedExpansionJoin(run,prior,actor,message,now)
          ? {status:"joined",runId:run.id} : reconcileRun(run, actor, handshake, now);
        if (reconciliation.status === "pending") {
          pendingConnections=Object.values(run.connections).filter(c=>c.expires>now).map(c=>c.id);
          return;
        }
        if(prior && message.resumeRunId!==run.id) {
          run.handoffs ??= {};
          run.handoffs[actor]={visit:message.visitId,alias:message.resumeRunId,source:prior.id};
        }
        if(verifiedResume(run,actor,message)) {
          wireRun=message.resumeRunId;
          checkpointRun=run.handoffs[actor].source;
        }
        if (prior) retiredSource = {key:"g:"+[...prior.roster].sort().join(":"),id:prior.id};
      } else if (run.visits?.[actor] && message.action !== "close") {
        if (message.visitId !== run.visits[actor] || message.runId !== run.id) { ignoredClose=true; return; }
      }
      // Compare only on explicit hello, not arbitrary delayed close/report traffic.
      if (message.action === "hello" && !this.localPublisher) {
        const memberships = await this.state.storage.get(roster.map(v => "m:" + v));
        const previous = member => memberships.get("m:" + member);
        if (roster.some(v => previous(v)?.epoch !== undefined && previous(v).epoch !== group.epoch
            && previous(v).expires >= connection.expires)) { staleMembership = true; return; }
        if (roster.some(v => previous(v) && previous(v).epoch !== group.epoch)) {
          group.epoch = crypto.randomUUID(); group.wins = {};
          diagnostic("hotspot",{reason:"membership-reset",count:roster.length});
          // Keep finalized run assignments even when fairness resets.
        }
        const changed = {};
        for (const member of roster) {
          const old = previous(member);
          const value = {epoch:group.epoch, expires:Math.max(old?.expires ?? 0, connection.expires)};
          if (old?.epoch !== value.epoch || old?.expires !== value.expires) changed["m:"+member] = value;
        }
        membershipWrites = changed;
      }
      if (message.action !== "hello" && message.action !== "close" && message.action !== "leave"
          && run.connections[actor]?.id !== connection.id) { ignoredClose=true; return; }
      const priorCount = Object.keys(run.assignments).length, priorConflict = run.conflict;
      const previousTouched = run.touched;
      updateRun(run, actor, message, connection, now);
      await this.advanceRun(run,group,now);
      if (!priorConflict && run.conflict) diagnostic("hotspot",{reason:"conflict"});
      if (Object.keys(run.assignments).length > priorCount) diagnostic("hotspot",{reason:"finalized",count:Object.keys(run.assignments).length});
      // Heartbeats still get the current snapshot, but unchanged state does not
      // rewrite the group and its indexes. Five-minute liveness checkpoints
      // remain comfortably inside the 45-minute TTL; lease changes are immediate.
      run.touched = previousTouched;
      if (JSON.stringify(group) !== persisted || now - previousTouched >= LIVENESS_CHECKPOINT) {
        try { this.usage?.require(32); } catch (error) { limited={retry:error.retryAfterSeconds,reason:"storage_budget"}; return; }
        if (Object.keys(membershipWrites).length) await this.state.storage.put(membershipWrites);
        run.touched = now; run.revision++; group.touched = now;
        if(dirty)dirty.set(key,{group,now});
        else this.save(key, group, now);
        // Remove only the verified predecessor, after successful admission. It must not
        // leave an orphan singleton epoch blocking the next visit to this lobby.
        if (retiredSource && retiredSource.key !== key) {
          const source=this.load(retiredSource.key);
          if(source?.runs?.[room]?.id===retiredSource.id) {
            delete source.runs[room]; this.save(retiredSource.key,source,now);
          }
        }
        if(!dirty)await this.arm();
      }
      publication = { roster, room, payload: snapshot(run, group.wins, now), terminal:run.ended===true };
    };
    if(dirty)await apply();else await this.state.blockConcurrencyWhile(apply);
    if (limited?.retry) {
      diagnostic("hotspot", {reason:limited.reason,result:"rejected",retrySeconds:limited.retry});
      return new Response(null,{status:429,headers:{"retry-after":String(limited.retry),"x-safari-limit-reason":limited.reason==="storage_budget"?"storage-budget":"unspecified"}});
    }
    if (reconciliation?.status === "pending") return Response.json({reconciliation,connections:pendingConnections});
    if (staleMembership) return new Response(null,{status:409});
    if (ignoredClose) return Response.json({ignored:true});
    if (!publication) { diagnostic("hotspot",{reason:"capacity"}); return new Response(null,{status:503}); }
    return Response.json({...publication.payload,...(wireRun ? {wireRun,checkpointRun} : {}),...(retiredSource ? {expandedFrom:retiredSource.id} : {}),...(message.action==="leave" && message.visitEnded===true && publication.terminal ? {visitEnded:true} : {}),...(reconciliation?{reconciliation}: {})});
  }
  async history(path,input) {
    const response=await this.env.PARTY_COORDINATION.get(this.env.PARTY_COORDINATION.idFromName('parties-v1'))
      .fetch('https://coord.internal'+path,{method:'POST',body:JSON.stringify(input)});
    if(!response.ok)throw new Error('Party history unavailable');
    return response.json();
  }
  async advanceRun(run,group,now) {
    const recordAnnouncer=async()=>{
      if(!run.announcerFrozen || run.announcerRecorded)return;
      if(this.localPublisher)await this.history('/announcer',{roster:run.roster,actor:run.roster[0],room:run.room,
        connection:{expires:now},epoch:group.epoch,announcer:run.announcer,selectedAt:run.announcerSelectedAt});
      group.previousAnnouncer=run.announcer ?? group.previousAnnouncer;
      run.announcerRecorded=true;
    };
    if(!this.localPublisher){advance(run,group.wins,now);await recordAnnouncer();return;}
    const candidate=structuredClone(run),wins={...group.wins},stage=Object.keys(run.assignments).length;
    advance(candidate,wins,now);
    if(Object.keys(candidate.assignments).length===stage){advance(run,group.wins,now);await recordAnnouncer();return;}
    // One idempotent authority transaction decides each allocation batch using current
    // cross-lobby fairness. Retries cannot increment wins or reshuffle a finalized choice.
    const result=await this.history('/allocate',{roster:run.roster,actor:run.roster[0],room:run.room,
      connection:{expires:Math.max(now,...Object.values(run.connections).map(c=>c.expires))},run,stage});
    group.wins=result.wins;
    for(const key of ['assignments','assignedAt','initialDone','lateAt','displayed','notificationReady'])run[key]=result[key];
    advance(run,group.wins,now);await recordAnnouncer();
  }
  async arm(notBefore = 0) {
    const due=this.sql.exec("SELECT MIN(due) AS due FROM party_groups").toArray()[0].due;

    const deadline=Math.max(Date.now()+1,notBefore,due ?? Infinity);
    if (!Number.isFinite(deadline)) {
      if (!this.localPublisher && this.armedAt !== Infinity) await this.state.storage.deleteAlarm();
      this.armedAt = Infinity;
      return;
    }
    if (this.armedAt > Date.now() && this.armedAt <= deadline) return;
    const prior=await this.state.storage.getAlarm();
    if (prior===null || prior<=Date.now() || prior>deadline) {
      await this.alarmStorage.setAlarm(deadline);
      this.armedAt = deadline;
    } else this.armedAt = prior;
  }
  async alarm() {
    this.armedAt = undefined;
    const publications = [];
    let retryAt = 0;
    await this.state.blockConcurrencyWhile(async () => {
      const now=Date.now();
      try { this.usage?.require(32); } catch (error) { retryAt=now+error.retryAfterSeconds*1000; await this.alarmStorage.setAlarm(retryAt); return; }
      // History expiry is included in due, so one indexed pass handles both deadlines.
      const due=this.sql.exec("SELECT key,payload,touched FROM party_groups WHERE due<=? LIMIT 128",now).toArray();
      for (const row of due) {
        try { this.usage?.require(32); } catch (error) { retryAt=now+error.retryAfterSeconds*1000; break; }
        const group=JSON.parse(row.payload);
        if (row.touched < now-HISTORY_TTL) {
          this.sql.exec("DELETE FROM party_groups WHERE key=?",row.key);
          for (const member of group.roster) if ((await this.state.storage.get("m:"+member))?.epoch===group.epoch)
            await this.state.storage.delete("m:"+member);
          continue;
        }
        for (const [room,run] of Object.entries(group.runs)) {
          if (now-run.touched>RUN_TTL) { delete group.runs[room]; continue; }
          const at=nextDeadline(run,now-1);
          if (at!==null && at<=now) {
            const previous=Object.keys(run.assignments).length;
            await this.advanceRun(run,group,now);run.revision++;
            if (Object.keys(run.assignments).length>previous)
              diagnostic("hotspot",{reason:"finalized",count:Object.keys(run.assignments).length});
            publications.push({room,roster:group.roster,payload:snapshot(run,group.wins,now)});
          }
        }
        this.save(row.key,group,now);
      }
      // The fired alarm may still be visible to getAlarm while its handler is running.
      await this.arm(retryAt);
    });
    if(this.localPublisher){for(const value of publications)this.localPublisher(value);return;}
    for (const value of publications) this.state.waitUntil(this.env.SYNC_ROOM.get(this.env.SYNC_ROOM.idFromName(value.room))
      .fetch("https://sync.internal/hotspots", { method:"POST", body:JSON.stringify(value) }).catch(() => {}));
  }
}
