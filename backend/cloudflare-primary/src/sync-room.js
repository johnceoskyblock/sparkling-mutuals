import { PartyCoordination } from "./party-coordination.js";
import { verifyToken, hmac } from "./crypto.js";
import { TRANSPORT_FEATURE, batchFrames, completionRefresh, transportVersion } from "./sync-transport.js";
import { RUN_FEATURE, COMPLETION_FEATURE, modernHello, completionPayload, packRows, completionEnvelope } from "./run-sync.js";
import { validHotspotMessage, validPreference } from "./hotspot-state.js";
import { diagnostic } from "./diagnostics.js";
const MAX_MESSAGE_BYTES = 4096;
const AGGREGATE_VALUES = 39;
const LEGACY_AGGREGATE_VALUES = 38;
const PROTOCOL_VERSION_INDEX = 33;
const PROTOCOL_VERSION = 3;
const MAX_NEST_MASK = (1 << 13) - 1;
const MAX_ROOM_SOCKETS = 128;
const MESSAGE_WINDOW_MILLIS = 10_000;
const MAX_MESSAGES_PER_WINDOW = 40;
const ALLOWED_TYPES = new Set(["A", "N", "U", "S"]);

// Preserve the admitted client's visit identity on the wire. Peers and storage use the canonical run.
function clientFrame(frame,attachment) {
  // Legacy clients key off leader, so never expose a fallback's notices to peers.
  if(frame.type==='hotspots' && 'announcer' in frame.payload && frame.payload.announcer!==attachment.rawSelf)
    frame={...frame,payload:{...frame.payload,notifications:[]}};
  const alias=attachment.wireRun;
  if(!alias)return frame;
  if(frame.type==='hotspots' && frame.payload.run===attachment.runId)
    return {...frame,payload:{...frame.payload,run:alias}};
  if(frame.runId!==attachment.runId)return frame;
  if(frame.kind==='C')return {...frame,runId:alias,payload:JSON.stringify({...JSON.parse(frame.payload),runId:alias})};
  return {...frame,runId:alias};
}
/** Hibernating per-lobby relay. Public account UUIDs are retained only for bounded party coordination; auth tokens are never retained. */
export function canonicalLobbyId(value) {
  return value.toLowerCase().replace(/^mini(?=\d)/, "m");
}

export class SyncRoom {
  constructor(state, env) {
    this.state = state;
    this.env = env;
    this.coordinationRetryAt = 0;
    this.coordinationLoaded = false;
    this.hotspotDeliveries = new WeakMap();
    this.acceptedReports = new WeakMap();
    this.hotspotSnapshots = new WeakMap();
    this.operations = new WeakMap();
    this.buffered = new WeakMap();
    this.checkpoints = new Map();
    this.checkpointCommits = new Map();
    this.localAuthority=null;
  }

  async fetch(request) {
    if (request.method === "POST" && new URL(request.url).pathname === "/hotspots") {
      this.publishHotspots(await request.json());
      return new Response(null, {status:204});
    }
    if (request.headers.get("upgrade")?.toLowerCase() !== "websocket") {
      return new Response(null, { status: 426 });
    }
    const metadata = JSON.parse(request.headers.get("x-sync-metadata") ?? "null");
    if (!validMetadata(metadata)) return new Response(null, { status: 400 });

    await this.loadCoordinationCooldown();
    if(Date.now()<this.coordinationRetryAt)return new Response(null,{status:this.coordinationCause==='storage-budget'?429:503,
      headers:{[this.coordinationCause==='storage-budget'?'x-safari-limit-reason':'x-safari-error-reason']:this.coordinationCause ?? 'coordination-unavailable','retry-after':String(Math.max(1,Math.ceil((this.coordinationRetryAt-Date.now())/1000)))}});
    const sockets = this.state.getWebSockets().filter(socket => activeSocket(socket.deserializeAttachment()));
    const group = this.findGroup(metadata);
    const duplicates = sockets.filter(socket => {
      const other = socket.deserializeAttachment();
      return other?.group === group && other?.self === metadata.self;
    });
    if (sockets.length >= MAX_ROOM_SOCKETS && duplicates.length === 0) {
      return new Response(null,{status:429,headers:{'retry-after':'30','x-safari-limit-reason':'sync-room-full'}});
    }

    const sharedSparkling = this.sparklingSnapshot(group);
    const pair = new WebSocketPair();
    const client = pair[0];
    const server = pair[1];
    const attachment = {
      self: metadata.self,
      roster: metadata.roster,
      subject: metadata.subject,
      lease: metadata.lease,
      group,
      rawSelf: metadata.rawSelf, rawRoster: metadata.rawRoster, roomKey: metadata.roomKey,
      connectionId: crypto.randomUUID(), modern: transportVersion(request.headers) >= 2, efficient: transportVersion(request.headers) >= 3, replayReady:false,
      latest: {}, sharedSparkling:transportVersion(request.headers)>=2?"0,0,0,0":sharedSparkling,
      lastSequence: 0,
      messageWindowStartedAt: Date.now(),
      messagesInWindow: 0
    };
    for (const duplicate of duplicates) {
      this.terminate(duplicate, 1000, "connection replaced");
    }
    this.state.acceptWebSocket(server);
    server.serializeAttachment(attachment);
    try {
      const alarm = await this.state.storage.getAlarm();
      if (alarm === null || alarm > metadata.lease.expiresAt)
        await this.state.storage.setAlarm(metadata.lease.expiresAt);
      await this.welcome(server,attachment);
      if (!attachment.modern) {
      server.send(JSON.stringify({type:"sparklings", payload:sharedSparkling}));
      for (const socket of this.state.getWebSockets()) {
        if (socket === server) continue;
        const other = socket.deserializeAttachment();
        if (!activeSocket(other) || other.group !== group || other.self === metadata.self) continue;
        for (const latest of Object.values(other.latest ?? {})) {
          server.send(JSON.stringify(latest));
        }
      }
      }
      this.publishPresence(group);
      return new Response(null, { status: 101, webSocket: client });
    } catch (error) {
      this.terminate(server, 1011, "connection setup failed");
      throw error;
    }
  }

  async welcome(server,attachment) {
      let preferenceEnabled = attachment.rawRoster && this.env?.PARTY_COORDINATION && Date.now() >= this.coordinationRetryAt;
      if (preferenceEnabled) {
        try {
          const preference = await this.preference(attachment);
          const current=server.deserializeAttachment();
          if(!activeSocket(current) || current.connectionId!==attachment.connectionId)return;
          attachment=current;attachment.preference=preference;
          server.serializeAttachment(attachment);
        } catch {
          preferenceEnabled = false;
          diagnostic("hotspot",{reason:"capacity",result:"rejected"});
        }
      }
      server.send(JSON.stringify({ hotspotPreference:attachment.preference, type: "welcome", self: attachment.self, connectionId:attachment.connectionId,
        roster: attachment.roster, features: [...(attachment.efficient?[TRANSPORT_FEATURE,"roster-expand-v1","visit-ended-v1"]:[]), "room-sparklings-v1", ...(attachment.rawRoster && this.env?.PARTY_COORDINATION ? [RUN_FEATURE,COMPLETION_FEATURE] : []), ...(attachment.rawRoster && this.env?.PARTY_COORDINATION ? ["biome-reports-v1", ...(Date.now() >= this.coordinationRetryAt ? ["hotspots-v1","hotspot-announcer-v1",...(preferenceEnabled ? ["hotspot-preferences-v1"] : [])] : [])] : [])] }));
  }
  async expand(socket,a,v) {
    const ids=v.roster;
    if(!a.replayReady || a.coordinationLeft || v.visitId!==a.visitId || v.runId!==(a.wireRun ?? a.runId)
        || v.connectionId!==a.connectionId || !Array.isArray(ids) || ids.length<=a.rawRoster.length
        || ids.length>4 || new Set(ids).size!==ids.length || !ids.every(id=>typeof id==='string' && /^[0-9a-f]{32}$/.test(id))
        || !a.rawRoster.every(id=>ids.includes(id))) {
      this.terminate(socket,1008,'reconnect for roster change');return;
    }
    const roster=await Promise.all(ids.map(id=>hmac(this.env.ROOM_HMAC_SECRET,'member:'+a.roomKey+':'+id)));
    await this.saveCheckpoint('r:'+a.runId+':'+a.self,{sender:a.self,value:a.completionState,at:Date.now(),sparkling:a.sharedSparkling,latest:a.latest});
    const current=socket.deserializeAttachment();
    if(!activeSocket(current) || current.connectionId!==a.connectionId)return;
    const group=this.findGroup({roster});
    if(this.state.getWebSockets().some(p=>{const o=p.deserializeAttachment();return p!==socket && activeSocket(o) && o.group===group && o.self===a.self;})){
      this.terminate(socket,1008,'reconnect for roster change');return;
    }
    const next={self:a.self,subject:a.subject,lease:current.lease,roomKey:a.roomKey,rawSelf:a.rawSelf,
      rawRoster:ids,roster,group,connectionId:crypto.randomUUID(),efficient:true,modern:true,replayReady:false,
      lastSequence:a.lastSequence,messageWindowStartedAt:a.messageWindowStartedAt,messagesInWindow:a.messagesInWindow,
      latest:{},sharedSparkling:'0,0,0,0',expansion:{visit:a.visitId,run:a.runId,sparkling:a.sharedSparkling}};
    this.buffered.delete(socket);this.acceptedReports.delete(socket);this.hotspotSnapshots.delete(socket);this.hotspotDeliveries.delete(socket);
    socket.serializeAttachment(next);
    this.publishPresence(a.group);
    await this.welcome(socket,next);
    this.publishPresence(group);
  }
  webSocketMessage(socket, message) {
    const prior=this.operations.get(socket);
    const operation=prior ? prior.catch(()=>{}).then(()=>this.handleMessage(socket,message)) : this.handleMessage(socket,message);
    if(prior || typeof message==="string" && (message.includes('"H"') || message.includes('"batch"') || message.includes('"renew"') || message.includes('"expand"'))) {
      this.operations.set(socket,operation);
      operation.finally(()=>{if(this.operations.get(socket)===operation)this.operations.delete(socket);}).catch(()=>{});
    }
    return operation;
  }
  async handleMessage(socket, message, batched = false) {
    const attachment = socket.deserializeAttachment();
    if (attachment?.closed) return;
    if (!attachment?.lease || attachment.lease.expiresAt <= Date.now()) {
      this.terminate(socket, 1000, "connection renewal required");
      return;
    }
    if (typeof message !== "string" || new TextEncoder().encode(message).byteLength > MAX_MESSAGE_BYTES) {
      this.terminate(socket, 1009, "message too large");
      return;
    }
    if (!batched && !allowMessage(attachment, Date.now())) {
      this.terminate(socket, 1008, "message rate exceeded");
      return;
    }
    socket.serializeAttachment(attachment);
    let value;
    try {
      value = JSON.parse(message);
    } catch {
      return;
    }
    if(!batched && value?.type==='expand' && attachment.efficient) {
      try {await this.expand(socket,attachment,value);}catch{this.terminate(socket,1011,'roster change failed');}
      return;
    }
    if(!batched && value?.type==='renew' && attachment.efficient) {
      if(attachment.lease.expiresAt-Date.now()>120000) {
        socket.send(JSON.stringify({type:'renewed',expiresInMillis:attachment.lease.expiresAt-Date.now()}));return;
      }
      try {
        const session=await verifyToken(this.env,'Bearer '+value.token);
        if(!session || session.sub!==attachment.subject) {this.terminate(socket,1008,'session renewal rejected');return;}
        const response=await this.env.SYNC_ADMISSION.get(this.env.SYNC_ADMISSION.idFromName('global'))
          .fetch('https://cache.internal/sync-renew',{method:'POST',body:JSON.stringify({subject:attachment.subject,id:attachment.lease.id})});
        if(response.status===401){this.terminate(socket,1008,'lease expired');return;}
        if(!response.ok)throw new Error('Lease renewal failed');
        const lease=await response.json(),current=socket.deserializeAttachment();
        if(!activeSocket(current) || current.connectionId!==attachment.connectionId)return;
        current.lease=lease;delete current.coordinationHello;socket.serializeAttachment(current);
        // Refresh authority continuity before acknowledging, without replaying the room.
        if(current.lastHello)await this.coordinate(current,current.lastHello,socket);
        if(!activeSocket(socket.deserializeAttachment()) || Date.now()<this.coordinationRetryAt)return;
        socket.send(JSON.stringify({type:'renewed',expiresInMillis:lease.expiresAt-Date.now()}));
      } catch {await this.suspendCoordination(30);}
      return;
    }
    if(!batched && value?.type==='batch'  && attachment.efficient) {
      const frames=batchFrames(value,validState,attachment.lastSequence);
      if(!frames)return;
      for(const frame of frames)await this.handleMessage(socket,JSON.stringify(frame),true);
      return;
    }
    if (!validState(value) || value.sequence <= attachment.lastSequence) return;
    if (value.kind === "H") {
      if (!attachment.rawRoster || !this.env?.PARTY_COORDINATION || Date.now() < this.coordinationRetryAt) return;
      let message;
      try { message = JSON.parse(value.payload); } catch { return; }
      if (!validHotspotMessage(message, attachment.rawRoster)) return;
      attachment.lastSequence = value.sequence;
      socket.serializeAttachment(attachment);
      if (attachment.modern) {
        if (message.action === "hello") {
          if (!modernHello(message)) return;
          if(attachment.visitId && attachment.visitId!==message.visitId)delete attachment.pendingReports;
          attachment.visitId=message.visitId;
          socket.serializeAttachment(attachment);
        } else if (!attachment.runId) {
          if(!attachment.visitId && message.action==="report")attachment.visitId=message.visitId;
          if(message.action==="report" && message.visitId===attachment.visitId) {
            attachment.pendingReports ??= {}; attachment.pendingReports[message.player]={message,at:Date.now()}; socket.serializeAttachment(attachment);
          }
          return;
        } else {
          if(message.visitId!==attachment.visitId || message.runId!==(attachment.wireRun ?? attachment.runId))return;
          message.runId=attachment.runId;
        }
      }
      try {
        if (message.action === "hello") {
          if (validPreference(message.hotspotPreference) && message.hotspotPreference.join() !== attachment.preference?.join()) {
            attachment.preference = await this.preference(attachment,message.hotspotPreference);
            socket.serializeAttachment(attachment);
          }
          message.hotspotPreference = attachment.preference;
        }
        await this.coordinate(attachment, message, socket);
      }
      catch {
        diagnostic('hotspot',{reason:'service_unavailable',result:'rejected'});
        await this.suspendCoordination(30);
      }
      return;
    }
    if (attachment.modern && (!attachment.runId || !attachment.replayReady)) return;
    if(value.kind==='F') {
      if(!attachment.efficient || !attachment.completion)return;
      const refresh=completionRefresh(value.payload), baseline=attachment.completionState;
      if(refresh.runId!==(attachment.wireRun ?? attachment.runId) || refresh.visitId!==attachment.visitId)return;
      attachment.lastSequence=value.sequence;
      if(!baseline || (baseline.revision ?? baseline.seq)!==refresh.revision) {
        socket.serializeAttachment(attachment);
        socket.send(JSON.stringify({type:'completion-resync',runId:attachment.wireRun ?? attachment.runId,visitId:attachment.visitId}));return;
      }
      baseline.at=Date.now();baseline.seq=value.sequence;
      socket.serializeAttachment(attachment);
      const frame=completionEnvelope(baseline,attachment.self,Date.now());
      for(const peer of this.state.getWebSockets()) {
        const other=peer.deserializeAttachment();
        if(peer!==socket && activeSocket(other) && other.group===attachment.group && other.runId===attachment.runId && other.completion)this.deliver(peer,frame);
      }
      return;
    }
    if (value.kind === "C") {
      if (!attachment.modern || !attachment.completion) return;
      const payload=completionPayload(value.payload);
      if (!payload || payload.runId!==(attachment.wireRun ?? attachment.runId) || payload.visitId!==attachment.visitId) return;
      attachment.lastSequence=value.sequence;
      attachment.completionState={run:attachment.runId,visit:payload.visitId,seq:value.sequence,revision:value.sequence,at:Date.now(),rows:packRows(payload.rows)};
      socket.serializeAttachment(attachment);
      const frame=completionEnvelope(attachment.completionState,attachment.self,Date.now());
      for(const peer of this.state.getWebSockets()) {
        const other=peer.deserializeAttachment();
        if(peer!==socket && activeSocket(other) && other.group===attachment.group && other.runId===attachment.runId && other.completion) this.deliver(peer,frame);
      }
      return;
    }
    attachment.lastSequence = value.sequence;
    const outgoing = { type: "state", sender: attachment.self, sequence: value.sequence,
      kind: value.kind, payload: value.payload, ...(attachment.runId?{runId:attachment.runId}: {}) };
    if (value.kind === "N" && attachment.latest.N !== undefined) {
      outgoing.payload = mergeNests(attachment.latest.N.payload, outgoing.payload);
    }
    if (value.kind === "S" && attachment.latest.S !== undefined) {
      outgoing.payload = mergeSparkling(attachment.latest.S.payload, outgoing.payload);
    }
    if ((value.kind === "A" || value.kind === "N" || value.kind === "S")
      && attachment.latest[value.kind]?.payload === outgoing.payload) {
      socket.serializeAttachment(attachment);
      return;
    }
    if (value.kind === "A" || value.kind === "N" || value.kind === "S") attachment.latest[value.kind] = outgoing;
    if (value.kind === "B") {
      const key = "B:" + value.payload;
      if (attachment.latest[key]) { socket.serializeAttachment(attachment); return; }
      attachment.latest[key] = outgoing;
    }
    socket.serializeAttachment(attachment);
    if (value.kind === "S") this.publishSparklings(attachment.group);
    // Public server chat already delivered these facts to current participants.
    // Keep the ordinary A snapshot for welcome replay (including older clients).
    if (value.catchUpOnly === true) return;
    const encoded = JSON.stringify(outgoing);
    for (const peer of this.state.getWebSockets()) {
      if (peer === socket) continue;
      const other = peer.deserializeAttachment();
      if (!activeSocket(other) || other.group !== attachment.group) continue;
      if(other.modern && (!attachment.runId || other.runId!==attachment.runId)) continue;
      this.deliver(peer,outgoing);
    }
  }

  sparklingSnapshot(group, runId = null) {
    let combined = "0,0,0,0";
    for (const socket of this.state.getWebSockets()) {
      const other = socket.deserializeAttachment();
      if (!activeSocket(other) || other.group !== group || runId && other.runId !== runId) continue;
      if (other.sharedSparkling) combined = mergeSparkling(combined, other.sharedSparkling);
      if (other.latest?.S) combined = mergeSparkling(combined, other.latest.S.payload);
    }
    return combined;
  }
  publishSparklings(group) {
    for (const socket of this.state.getWebSockets()) {
      const other=socket.deserializeAttachment();
      if(!activeSocket(other) || other.group!==group || other.modern && !other.runId) continue;
      const payload=this.sparklingSnapshot(group,other.modern?other.runId:null);
      if(other.sharedSparkling===payload)continue;
      other.sharedSparkling=payload;socket.serializeAttachment(other);
      this.deliver(socket,{type:"sparklings",payload,...(other.runId?{runId:other.runId}: {})});
    }
  }
  deliver(socket, frame) {
    const value=socket.deserializeAttachment();
    if(value?.modern && !value.replayReady) {
      const pending=this.buffered.get(socket) ?? [];
      if(pending.length>=128) { this.terminate(socket,1011,"replay overflow"); return; }
      pending.push(frame);this.buffered.set(socket,pending);return;
    }
    try { socket.send(JSON.stringify(clientFrame(frame,value))); } catch {}
  }
  async replay(socket, payload, reconciliation) {
    let own=socket.deserializeAttachment();
    if(!activeSocket(own))return;
    own.runId=reconciliation.runId;
    own.sharedSparkling=this.sparklingSnapshot(own.group,own.runId);
    socket.serializeAttachment(own);
    // Disconnected C reporters are checkpointed once on close, never every refresh.
    const checkpointKey="r:"+own.runId+":room";
    await this.flushCheckpoints(checkpointKey);
    const records=await this.state.storage.list({prefix:"r:"+own.runId+":",limit:5});
    // Legacy per-sender rows remain readable until their regular expiry.
    const retained=new Map();
    for(const row of records.values())for(const item of row.senders ? Object.values(row.senders) : [row]){
      const old=retained.get(item.sender);
      if(!old){retained.set(item.sender,item);continue;}
      const [earlier,later]=old.at<=item.at ? [old,item] : [item,old];
      retained.set(item.sender,{...later,latest:{...earlier.latest,...later.latest},
        value:(earlier.value?.at ?? -1)>(later.value?.at ?? -1) ? earlier.value : later.value,
        sparkling:mergeSparkling(earlier.sparkling ?? '0,0,0,0',later.sparkling ?? '0,0,0,0')});
    }
    own=socket.deserializeAttachment(); if(!activeSocket(own) || own.runId!==reconciliation.runId)return;
    const send=frame=>socket.send(JSON.stringify(clientFrame(frame,own)));
    send({type:"reconcile",version:1,connectionId:own.connectionId,visitId:own.visitId,...reconciliation});
    send({type:"hotspots",payload});
    let sparkling=this.sparklingSnapshot(own.group,own.runId);
    for(const record of retained.values())if(record.sparkling)sparkling=mergeSparkling(sparkling,record.sparkling);
    own.sharedSparkling=sparkling;socket.serializeAttachment(own);
    send({type:"sparklings",runId:own.runId,payload:sparkling});
    const completions=new Map([...retained.values()].filter(v=>v.value).map(v=>[v.sender,v.value]));
    const activeSenders=new Set(this.state.getWebSockets().map(p=>p.deserializeAttachment()).filter(v=>activeSocket(v) && v.runId===own.runId && v.latest?.A).map(v=>v.self));
    for(const record of retained.values())if(!activeSenders.has(record.sender))
      for(const frame of Object.values(record.latest ?? {}))send({...frame,inventoryFresh:false,runId:own.runId});
    for(const peer of this.state.getWebSockets()) {
      const other=peer.deserializeAttachment();
      if(!activeSocket(other) || other.group!==own.group || other.runId!==own.runId)continue;
      if(other.completionState)completions.set(other.self,other.completionState);
      if(peer===socket)continue;
      for(const frame of Object.values(other.latest ?? {}))send(frame);
    }
    if(own.completion)for(const [sender,value] of completions) {
      const frame=completionEnvelope(value,sender,Date.now());if(frame)send(frame);
    }
    send({type:"replay-complete",version:1,connectionId:own.connectionId,visitId:own.visitId,runId:own.runId});
    own.replayReady=true;socket.serializeAttachment(own);
    for(const frame of this.buffered.get(socket) ?? [])if(!frame.runId || frame.runId===own.runId)this.deliver(socket,frame);
    this.buffered.delete(socket);
  }

  async suspendCoordination(wait, reason = "Party sync unavailable") {
    this.coordinationCause=reason==='storage-budget' ? reason : 'coordination-unavailable';
    this.coordinationRetryAt=Math.max(this.coordinationRetryAt,Date.now()+wait*1000);
    // Even when Cloudflare storage itself is unavailable, clients must not remain falsely ready.
    try { await this.state.storage.put('coordination-storage-retry-at',{until:this.coordinationRetryAt,reason:this.coordinationCause,policy:3}); }
    catch { diagnostic('hotspot',{reason:'service_unavailable',result:'rejected'}); }
    for(const peer of this.state.getWebSockets()) {
      if(!activeSocket(peer.deserializeAttachment()))continue;
      try { peer.send(JSON.stringify({type:'hotspots-unavailable',reason:reason === 'storage-budget' ? reason : 'coordination-unavailable',retrySeconds:wait})); } catch {}
      this.terminate(peer,1013,reason === 'storage-budget' ? reason : 'Party sync unavailable');
    }
  }

  async loadCoordinationCooldown() {
    if (this.coordinationLoaded) return;
    const saved=await this.state.storage.get('coordination-storage-retry-at');
    // Ignore obsolete application-allocation shutdowns; retain actual service outages.
    if(saved?.policy===3 && Number.isSafeInteger(saved.until)){
      this.coordinationRetryAt=Math.max(this.coordinationRetryAt,saved.until);
      this.coordinationCause=saved.reason==='storage-budget'?saved.reason:'coordination-unavailable';
    }
    this.coordinationLoaded = true;
  }

  async coordinate(attachment, message, socket = null, disconnectedConnections = null) {
    await this.loadCoordinationCooldown();
    if (message.action !== "close" && Date.now() < this.coordinationRetryAt) return;
    // A successfully reconciled unchanged hello remains valid for this transport's
    // lease (at most ten minutes, inside the 45-minute run TTL). New connections
    // and semantic changes still reconcile; hibernation retains the checkpoint.
    let signature=null;
    if (message.action === 'hello') {
      const canonical=JSON.stringify({...message,present:[...message.present].sort(),
        locked:Object.fromEntries(Object.entries(message.locked).sort())});
      const digest=await crypto.subtle.digest('SHA-256',new TextEncoder().encode(canonical));
      signature=Array.from(new Uint8Array(digest),v=>v.toString(16).padStart(2,'0')).join('');
    }
    // Only suppress successfully accepted, identical reports for this run/visit.
    // After hibernation the first retry refreshes the authority snapshot again.
    const accepted=socket && this.acceptedReports.get(socket);
    const latest=socket && this.hotspotDeliveries.get(socket);
    if(message.action==='report' && latest && accepted?.run===attachment.runId
        && accepted.visit===attachment.visitId && accepted.values[message.player]===message.biome) {
      this.deliver(socket,JSON.parse(latest));
      return;
    }
    const shared=socket && this.hotspotSnapshots.get(socket);
    if(message.action==='report' && shared?.run===attachment.runId
        && shared.reports?.[message.player]===message.biome) {
      this.deliver(socket,{type:'hotspots',payload:shared});return;
    }
    const checkpoint=attachment.coordinationHello;
    if(signature && !attachment.coordinationLeft && checkpoint?.signature===signature && attachment.lease.expiresAt>Date.now()) {
      if(socket && attachment.modern) { const current=socket.deserializeAttachment();current.replayReady=true;socket.serializeAttachment(current); }
      return;
    }
    if(message.action==='close' && (attachment.coordinationLeft || !checkpoint && !attachment.coordinationAttempted))return;
    if(message.action==='hello' && socket) {
      const current=socket.deserializeAttachment();
      if(!activeSocket(current))return;
      current.coordinationAttempted=true; if(current.modern)current.lastHello=message; socket.serializeAttachment(current);
    }
    const request=new Request("https://coord.internal/update", {method:"POST",body:JSON.stringify({
        roster:attachment.rawRoster, actor:attachment.rawSelf, room:attachment.roomKey,
        connection:{id:attachment.connectionId, expires:attachment.lease.expiresAt}, message, ...(disconnectedConnections ? {disconnectedConnections} : {})
      })});
    const response=this.env.ROOM_LOCAL_COORDINATION==='true' && this.state.storage?.sql
      ? await this.authority().fetch(request)
      : await this.env.PARTY_COORDINATION.get(this.env.PARTY_COORDINATION.idFromName('parties-v1')).fetch(request.url,{method:'POST',body:await request.text()});
    if (!response.ok) {
      if (response.status === 429 || response.status >= 500) {
        const seconds = Number(response.headers.get('retry-after'));
        const wait = Number.isFinite(seconds) && seconds > 0 ? Math.min(86400, seconds) : 30;
        if(message.action!=='close')await this.suspendCoordination(wait,response.headers.get("x-safari-limit-reason"));
        return;
      }
      throw new Error("Coordination admission failed");
    }
    const {wireRun,checkpointRun,...payload} = await response.json();
    if (payload.reconciliation?.status === "pending") {
      // Only the lobby relay can attest that a specific old transport is gone.
      // IDs make this safe if a newer connection is admitted during this check.
      if(socket && !disconnectedConnections && Array.isArray(payload.connections)) {
        const live=new Set(this.state.getWebSockets().map(p=>p.deserializeAttachment())
          .filter(activeSocket).map(v=>v.connectionId));
        const gone=payload.connections.filter(id=>typeof id==="string" && !live.has(id)).slice(0,4);
        if(gone.length && activeSocket(socket.deserializeAttachment()))
          return this.coordinate(socket.deserializeAttachment(),message,socket,gone);
      }
      if(socket && !socket.deserializeAttachment().reconciliationPending) {
        const current=socket.deserializeAttachment();current.reconciliationPending=true;socket.serializeAttachment(current);
        diagnostic('hotspot',{reason:'reconciliation-pending'});
      }
      if(socket)socket.send(JSON.stringify({type:"reconcile",version:1,connectionId:attachment.connectionId,visitId:attachment.visitId,...payload.reconciliation,reason:"run-unconfirmed",retryAfterMillis:4000}));
      return;
    }
    if (!payload.ignored) {
      if(socket && (message.action==='leave' || message.action==='hello')) {
        const current=socket.deserializeAttachment();
        if(current.connectionId!==attachment.connectionId || current.visitId!==attachment.visitId)return;
        current.coordinationLeft=message.action==='leave';
        current.visitEnded=current.coordinationLeft && payload.visitEnded===true;
        socket.serializeAttachment(current);
      }
      if(socket && message.action==='report' && payload.run===attachment.runId) {
        const current=socket.deserializeAttachment();
        if(activeSocket(current) && current.runId===payload.run && current.visitId===attachment.visitId) {
          let accepted=this.acceptedReports.get(socket);
          if(accepted?.run!==payload.run || accepted?.visit!==current.visitId)
            accepted={run:payload.run,visit:current.visitId,values:{}};
          accepted.values[message.player]=message.biome;
          this.acceptedReports.set(socket,accepted);
        }
      }
      if(socket && (disconnectedConnections?.length || socket.deserializeAttachment().reconciliationPending)) {
        const current=socket.deserializeAttachment();delete current.reconciliationPending;socket.serializeAttachment(current);
        diagnostic('hotspot',{reason:'reconciliation-recovered',count:disconnectedConnections?.length ?? 0});
      }
      if (signature) for (const peer of this.state.getWebSockets()) {
        const value = peer.deserializeAttachment();
        if (value?.connectionId !== attachment.connectionId || value.closed) continue;
        value.coordinationHello = {signature,at:Date.now()};
        peer.serializeAttachment(value);
      }
      if(socket && attachment.modern && !attachment.replayReady && message.action==="hello" && payload.reconciliation) {
        const own=socket.deserializeAttachment(); if(!activeSocket(own) || own.connectionId!==attachment.connectionId)return;
        own.completion=message.capabilities.includes(COMPLETION_FEATURE);
        if(own.runId && own.runId!==payload.run) {own.latest={};delete own.completionState;own.sharedSparkling="0,0,0,0";}
        const transfer=own.expansion;
        if(transfer && transfer.visit===own.visitId && (transfer.run===payload.run || transfer.run===payload.expandedFrom))
          own.sharedSparkling=mergeSparkling(own.sharedSparkling,transfer.sparkling);
        delete own.expansion;
        own.wireRun=wireRun ?? null;
        if(checkpointRun && checkpointRun!==payload.run) {
          const key='r:'+checkpointRun+':room';
          await this.flushCheckpoints(key);
          const previous=await this.state.storage.get(key);
          const mask=previous?.senders?.[own.self]?.sparkling;
          if(mask)own.sharedSparkling=mergeSparkling(own.sharedSparkling,mask);
        }
        own.runId=payload.run;socket.serializeAttachment(own);
        await this.replay(socket,payload,payload.reconciliation);
        this.publishSparklings(own.group);
        const pending=own.pendingReports ?? {};delete own.pendingReports;
        // Re-read after replay to preserve its readiness flag.
        const current=socket.deserializeAttachment();delete current.pendingReports;socket.serializeAttachment(current);
        for(const entry of Object.values(pending))if(entry.message.visitId===current.visitId && activeSocket(current))
          await this.coordinate(current,{...entry.message,runId:current.runId},socket);
      }
      if(!attachment.modern && payload.run)for(const peer of this.state.getWebSockets()) {
        const other=peer.deserializeAttachment();
        if(activeSocket(other) && other.connectionId===attachment.connectionId) {
          other.runId=payload.run;
          for(const latest of Object.values(other.latest ?? {}))latest.runId=payload.run;
          peer.serializeAttachment(other);
          for(const target of this.state.getWebSockets()) {
            const recipient=target.deserializeAttachment();
            if(activeSocket(recipient) && recipient.modern && recipient.group===other.group && recipient.runId===other.runId)
              for(const latest of Object.values(other.latest ?? {}))this.deliver(target,latest);
          }
          this.publishSparklings(other.group);
        }
      }
      this.publishHotspots({roster:attachment.rawRoster, payload});
      // New authoritative admission can resolve waiting peers without their next poll.
      if(message.action==='hello' && !attachment.replayReady) this.wakePending(attachment, socket);

    }
  }
  wakePending(admitted, origin) {
    for(const peer of this.state.getWebSockets()) {
      const value=peer.deserializeAttachment();
      if(peer===origin || !activeSocket(value) || !sameRoster(value.rawRoster,admitted.rawRoster)
          || !value.reconciliationPending || !value.lastHello || value.pendingWake)continue;
      value.pendingWake=true;peer.serializeAttachment(value);
      const prior=this.operations.get(peer) ?? Promise.resolve();
      const operation=prior.catch(()=>{}).then(async()=>{
        const current=peer.deserializeAttachment();
        if(activeSocket(current) && current.reconciliationPending)await this.coordinate(current,current.lastHello,peer);
      }).catch(()=>this.suspendCoordination(30)).finally(()=>{
        const current=peer.deserializeAttachment();delete current.pendingWake;peer.serializeAttachment(current);
        if(this.operations.get(peer)===operation)this.operations.delete(peer);
      });
      this.operations.set(peer,operation);this.state.waitUntil(operation);
    }
  }
  publishHotspots(value) {
    const encoded = JSON.stringify({type:"hotspots", payload:value.payload});
    for (const peer of this.state.getWebSockets()) {
      const other = peer.deserializeAttachment();
      if (!activeSocket(other) || !sameRoster(other.rawRoster, value.roster)) continue;
      if(other.modern && (!other.runId || other.runId!==value.payload.run))continue;
      // A legacy guest may have joined the stale epoch just before a verified host
      // replaced it. Bind future updates to the current epoch; never carry old
      // objective/catch evidence across that boundary.
      if(!other.modern && other.runId!==value.payload.run
          && this.state.getWebSockets().some(socket=>{
            const current=socket.deserializeAttachment();
            return activeSocket(current) && current.modern && current.group===other.group
              && current.runId===value.payload.run && current.replayReady;
          })) {
        if(other.runId) {other.latest={};other.sharedSparkling="0,0,0,0";delete other.completionState;}
        other.runId=value.payload.run;delete other.coordinationHello;
        peer.serializeAttachment(other);
      }
      this.hotspotSnapshots.set(peer,value.payload);
      if(this.hotspotDeliveries.get(peer)===encoded)continue;
      try { this.deliver(peer,{type:"hotspots",payload:value.payload}); this.hotspotDeliveries.set(peer,encoded); } catch {}
    }
  }

  // Membership changes only: no polling, payload history, or extra client requests.
  publishPresence(group) {
    const peers = this.state.getWebSockets().filter(socket => {
      const value = socket.deserializeAttachment();
      return activeSocket(value) && value.group === group;
    });
    const members = [...new Set(peers.map(socket => socket.deserializeAttachment().self))].sort();
    const encoded = JSON.stringify({type:"presence", members});
    for (const peer of peers) { try { peer.send(encoded); } catch {} }
  }

  webSocketClose(socket, code, reason) {
    this.terminate(socket, 1000, "connection closed");
  }

  webSocketError(socket) {
    this.terminate(socket, 1011, "transport error");
  }

  terminate(socket, code, reason) {
    const attachment = socket.deserializeAttachment();
    if (attachment?.closed) return;
    diagnostic('websocket', {result:'closed',status:code});
    if (attachment) {
      if(attachment.runId && this.state.storage) {
        // Allow an already submitted leave to confirm terminal status. Transport
        // loss alone never establishes that a visit ended.
        this.state.waitUntil(Promise.resolve(this.operations.get(socket)).catch(()=>{}).then(()=>{
          const final=socket.deserializeAttachment();
          if(final.connectionId!==attachment.connectionId || final.visitEnded)return;
          return this.saveCheckpoint("r:"+final.runId+":"+final.self,{sender:final.self,value:final.completionState,
            at:Date.now(),sparkling:final.sharedSparkling,latest:final.latest});
        }));
      }
      attachment.closed = true;
      socket.serializeAttachment(attachment);
      this.publishPresence(attachment.group);
      if (attachment.rawRoster && this.env?.PARTY_COORDINATION) this.state.waitUntil(
        Promise.resolve(this.operations.get(socket)).catch(()=>{}).then(() =>
          this.coordinate(socket.deserializeAttachment(),{action:"close",version:1})).catch(() => {}));
      if (attachment.subject && attachment.lease) {
        const guard = this.env.SYNC_ADMISSION.get(this.env.SYNC_ADMISSION.idFromName("global"));
        this.state.waitUntil(guard.fetch("https://cache.internal/sync-release", {
          method: "POST", body: JSON.stringify({ subject: attachment.subject, id: attachment.lease.id })
        }).catch(() => {}));
      }
    }
    try { socket.close(code, reason); } catch { }
  }

  saveCheckpoint(key, checkpoint) {
    // Empty handshakes have nothing to replay. Serialize same-key close writes so
    // an older connection cannot overwrite newer catch evidence after an await.
    if(!checkpoint.value && (!checkpoint.sparkling || checkpoint.sparkling==='0,0,0,0')
        && !Object.keys(checkpoint.latest ?? {}).length)return Promise.resolve();
    const runKey=key.slice(0,key.lastIndexOf(":")+1)+"room";
    return new Promise((resolve,reject)=>{
      const queue=this.checkpoints.get(runKey);
      const entry={checkpoint,resolve,reject};
      if(queue){queue.push(entry);return;}
      this.checkpoints.set(runKey,[entry]);
      // All closes in this event-loop turn can share one row and transaction.
      setTimeout(()=>this.flushCheckpoints(runKey).catch(()=>{}),10);
    });
  }
  async flushCheckpoints(key) {
    const queue=this.checkpoints.get(key);
    if(!queue)return this.checkpointCommits.get(key);
    this.checkpoints.delete(key);
    const prior=this.checkpointCommits.get(key);
    const commit=Promise.resolve(prior).catch(()=>{}).then(()=>this.state.storage.transaction(async txn=>{
        const row=await txn.get(key) ?? {at:0,senders:{}};
        let changed=false;
        for(const {checkpoint:next} of queue){
          const old=row.senders[next.sender];
          const [older,newer]=old && old.at>next.at ? [next,old] : [old,next];
          const merged={...newer,latest:{...older?.latest,...newer.latest},
            sparkling:mergeSparkling(older?.sparkling ?? '0,0,0,0',newer.sparkling ?? '0,0,0,0'),
            value:(older?.value?.at ?? -1)>(newer.value?.at ?? -1) ? older.value : newer.value};
          if(old && merged.at-old.at<300000 && JSON.stringify({...merged,at:0})===JSON.stringify({...old,at:0}))continue;
          row.senders[next.sender]=merged;row.at=Math.max(row.at,merged.at);changed=true;
        }
        if(changed)await txn.put(key,row);
      }));
    this.checkpointCommits.set(key,commit);
    try {await commit;if(Math.random()<1/64)diagnostic('batch-commit',{stage:'checkpoint',count:queue.length});for(const entry of queue)entry.resolve();}
    catch(error){diagnostic('batch-failed',{stage:'checkpoint',count:queue.length});for(const entry of queue)entry.reject(error);throw error;}
    finally{if(this.checkpointCommits.get(key)===commit)this.checkpointCommits.delete(key);}

  }

  authority() {
    return this.localAuthority ??= new PartyCoordination(this.state,this.env,value=>this.publishHotspots(value));
  }
  async preference(attachment,order) {
    // Share only overlapping welcome reads. Completed reads must never mask a later
    // preference change in another lobby. Only the sender's order goes on the wire.
    if(order === undefined) {
      const key=[...attachment.rawRoster].sort().join(':');
      this.preferenceReads ??= new Map();
      let pending=this.preferenceReads.get(key);
      if(!pending) {
        pending=this.requestPreference(attachment,{readRoster:true}).finally(()=>this.preferenceReads.delete(key));
        this.preferenceReads.set(key,pending);
      }
      return (await pending).orders[attachment.rawSelf];
    }
    return (await this.requestPreference(attachment,{order})).order;
  }
  async requestPreference(attachment,fields) {
    const binding=this.env.PARTY_COORDINATION;
    const response=await binding.get(binding.idFromName('parties-v1')).fetch('https://coord.internal/preference',{
      method:'POST',body:JSON.stringify({actor:attachment.rawSelf,roster:attachment.rawRoster,room:attachment.roomKey,
        connection:{expires:attachment.lease.expiresAt},...fields})
    });
    if(!response.ok)throw new Error('Hotspot preferences unavailable');
    return response.json();
  }
  async alarm() {
    let next = Infinity;
    if(this.env.ROOM_LOCAL_COORDINATION==='true' && this.state.storage?.sql) {
      try {await this.authority().alarm();}
      catch {await this.suspendCoordination(30);await this.state.storage.setAlarm(Date.now()+30000);return;}
      const scheduled = await this.state.storage.getAlarm();
      if (scheduled > Date.now()) next=scheduled;
    }
    for (const socket of this.state.getWebSockets()) {
      const value = socket.deserializeAttachment();
      if (value?.closed) continue;
      if (!value?.lease || value.lease.expiresAt <= Date.now())
        this.terminate(socket, 1000, "connection renewal required");
      else next = Math.min(next, value.lease.expiresAt);
    }
    const expired=await this.state.storage.list({prefix:"r:",limit:512});
    const keys=[...expired].filter(([,v])=>Date.now()-v.at>=2700000).map(([k])=>k);
    for(const value of expired.values())if(value.at+2700000>Date.now())next=Math.min(next,value.at+2700000);
    if(keys.length)await this.state.storage.delete(keys);
    if (Number.isFinite(next) && await this.state.storage.getAlarm() !== next) await this.state.storage.setAlarm(next);
  }

  findGroup(metadata) {
    for (const socket of this.state.getWebSockets()) {
      const other = socket.deserializeAttachment();
      if (activeSocket(other) && sameRoster(other.roster, metadata.roster)) {
        return other.group;
      }
    }
    return crypto.randomUUID().replaceAll("-", "").slice(0, 16);
  }
}

function activeSocket(value) {
  return value && !value.closed && value.lease?.expiresAt > Date.now();
}

function validMetadata(value) {
  return value !== null && typeof value === "object" && typeof value.self === "string"
    && typeof value.subject === "string" && /^[A-Za-z0-9_-]{32,128}$/.test(value.subject)
    && typeof value.lease?.id === "string" && /^[a-f0-9-]{36}$/.test(value.lease.id)
    && Number.isSafeInteger(value.lease.expiresAt) && value.lease.expiresAt > Date.now()
    && value.lease.expiresAt <= Date.now() + 600_000
    && Array.isArray(value.roster) && value.roster.length >= 1 && value.roster.length <= 4
    && value.roster.includes(value.self)
    && new Set(value.roster).size === value.roster.length
    && value.roster.every(tag => typeof tag === "string" && tag.length >= 32 && tag.length <= 64);
}

/** Per-connection burst bound; authenticated clients still cannot flood a party room. */
export function allowMessage(attachment, now) {
  if (!attachment || !Number.isFinite(now)) return false;
  if (!Number.isFinite(attachment.messageWindowStartedAt)
    || now - attachment.messageWindowStartedAt >= MESSAGE_WINDOW_MILLIS
    || now < attachment.messageWindowStartedAt) {
    attachment.messageWindowStartedAt = now;
    attachment.messagesInWindow = 0;
  }
  attachment.messagesInWindow = Number.isSafeInteger(attachment.messagesInWindow)
    ? attachment.messagesInWindow + 1 : 1;
  return attachment.messagesInWindow <= MAX_MESSAGES_PER_WINDOW;
}

/** Only clients presenting the same complete frozen roster can share a room group. */
export function sameRoster(left, right) {
  if (!Array.isArray(left) || !Array.isArray(right) || left.length !== right.length) return false;
  const expected = new Set(left);
  return expected.size === left.length && new Set(right).size === right.length
    && right.every(value => expected.has(value));
}

function mergeNests(left, right) {
  return String(Number(left) | Number(right));
}

export function mergeSparkling(left, right) {
  const prior = left.split(",").map(Number);
  return right.split(",").map((value, index) => prior[index] | Number(value)).join(",");
}

export function validState(value) {
  if(value?.kind==='F')return Number.isSafeInteger(value.sequence) && value.sequence>0
    && value.catchUpOnly===undefined && completionRefresh(value.payload)!==null;
  if(value?.kind==="C")return Number.isSafeInteger(value.sequence) && value.sequence>0
    && value.catchUpOnly===undefined && completionPayload(value.payload)!==null;
  if (value?.kind === "H" || value?.kind === "B") return Number.isSafeInteger(value.sequence)
    && value.sequence > 0 && value.catchUpOnly === undefined && typeof value.payload === "string"
    && value.payload.length <= 3072 && (value.kind === "H" || /^[fcih]d$/.test(value.payload));
  if (value?.catchUpOnly !== undefined && (typeof value.catchUpOnly !== "boolean"
    || value.kind !== "A")) return false;
  if (!(value !== null && typeof value === "object" && Number.isSafeInteger(value.sequence)
    && value.sequence > 0 && ALLOWED_TYPES.has(value.kind)
    && typeof value.payload === "string" && value.payload.length <= 3072
    && /^[\d,-]*$/.test(value.payload))) return false;
  const values = value.payload.split(",").map(Number);
  if (values.some(number => !Number.isSafeInteger(number))) return false;
  if (value.kind === "A") {
    return ((values.length === AGGREGATE_VALUES && values[PROTOCOL_VERSION_INDEX] === PROTOCOL_VERSION)
      || (values.length === LEGACY_AGGREGATE_VALUES && values[PROTOCOL_VERSION_INDEX] === 2))
      && validAggregate(values);
  }
  if (value.kind === "U") {
    return values.length === 6 && between(values[0], 0, 256)
      && values.slice(1, 4).every(number => between(number, 0, 256))
      && between(values[4], -1, 2) && between(values[5], 0, 64);
  }
  if (value.kind === "S") {
    // 37 species, split into 30 low and 7 high bits: found and terminal catches.
    return /^\d+,\d+,\d+,\d+$/.test(value.payload) && values.length === 4 && values.every((number, index) =>
      between(number, 0, index % 2 === 0 ? 0x3fffffff : 0x7f));
  }
  return values.length === 1 && between(values[0], 0, MAX_NEST_MASK);
}

function validAggregate(values) {
  if (values.length === AGGREGATE_VALUES && !between(values[38], 0, 64)) return false;
  if (!values.slice(0, 9).every(number => between(number, 0, 256))) return false;
  if (!values.slice(9, 13).every(number => between(number, 0, 64))) return false;
  if (!between(values[13], 0, 256)
    || !values.slice(14, 17).every(number => between(number, 0, 256))) return false;
  if (!between(values[17], -1, 2) || !between(values[18], 0, 64)) return false;
  if (!values.slice(19, 23).every(number => between(number, 0, 64))) return false;
  if (!between(values[23], 0, 7) || !between(values[24], 0, 4)) return false;
  if (!values.slice(25, 33).every(number => between(number, 0, 1))) return false;
  return between(values[34], 0, 31) && between(values[35], 0, 7)
    && between(values[36], 0, 0xffff) && between(values[37], 0, 0xffff);
}

function between(value, minimum, maximum) {
  return value >= minimum && value <= maximum;
}
