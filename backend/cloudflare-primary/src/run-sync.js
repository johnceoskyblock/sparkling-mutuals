// Pure wire contracts shared by the relay, coordination authority and tests.
export const RUN_FEATURE = "run-reconciliation-v1";
export const COMPLETION_FEATURE = "critter-completion-v1";
export const COMPLETION_TTL = 45000;
export const runUuid = value => typeof value === "string" && /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(value);
export const modernHello = value => value?.action === "hello" && Array.isArray(value.capabilities) && value.capabilities.includes(RUN_FEATURE);
export function validRunFields(value) {
  if (modernHello(value)) return runUuid(value.visitId) && (value.resumeRunId === null || runUuid(value.resumeRunId))
    && typeof value.ticketed === "boolean" && value.capabilities.length <= 4
    && value.capabilities.every(v => typeof v === "string" && v.length <= 64);
  return value.visitId === undefined || runUuid(value.visitId) && (value.runId == null || runUuid(value.runId));
}
export function verifiedResume(run,actor,message) {
  const handoff=run.handoffs?.[actor];
  return !!handoff && handoff.visit===message.visitId && handoff.alias===message.resumeRunId;
}
export function reconcileRun(run, actor, message, now) {
  if (!modernHello(message)) return {status:"legacy",runId:run.id};
  const known = run.visits?.[actor];
  if (known === message.visitId && (!message.resumeRunId || message.resumeRunId === run.id || verifiedResume(run,actor,message))) return {status:"resumed",runId:run.id};
  if (message.resumeRunId && message.resumeRunId !== run.id) return {status:"pending",runId:null};
  if (!Object.keys(run.participants).length) return {status:"new",runId:run.id};
  const live = Object.entries(run.connections).some(([member,c]) => member !== actor && c.expires > now && !run.departed[member] && (run.visits?.[member] || run.ticketed?.[member] && run.reports[member]));
  if (live && (!known || known === message.visitId)) return {status:"joined",runId:run.id};
  return {status:"pending",runId:null};
}
export function completionPayload(text) {
  if (typeof text !== "string" || text.length > 3072) return null;
  let value; try { value=JSON.parse(text); } catch { return null; }
  if (value?.version !== 1 || !runUuid(value.runId) || !runUuid(value.visitId) || !Array.isArray(value.rows) || value.rows.length !== 37) return null;
  if (!value.rows.every(row => Array.isArray(row) && row.length===3 && row.every((v,i)=>Number.isSafeInteger(v) && v>=0 && v<=(i===0?7:256)))) return null;
  return value;
}
// Five bytes per row keep hibernation attachments compact without changing the JSON wire format.
export function packRows(rows) {
  const bytes=[]; for(const [flags,checks,captures] of rows) bytes.push(flags,checks&255,checks>>8,captures&255,captures>>8);
  return btoa(String.fromCharCode(...bytes));
}
export function unpackRows(text) {
  const bytes=Uint8Array.from(atob(text),c=>c.charCodeAt(0));
  if(bytes.length!==185)throw new Error("Invalid completion attachment");
  return Array.from({length:37},(_,i)=>{const n=i*5;return [bytes[n],bytes[n+1]|bytes[n+2]<<8,bytes[n+3]|bytes[n+4]<<8];});
}
export function completionEnvelope(value, sender, now) {
  if (!value || now-value.at>=COMPLETION_TTL || now<value.at) return null;
  return {type:"state",sender,sequence:value.seq,kind:"C",runId:value.run,ageMillis:now-value.at,
    payload:JSON.stringify({version:1,runId:value.run,visitId:value.visit,rows:unpackRows(value.rows)})};
}

// At most 14 smaller rosters: no account-wide scan and no continuity inferred from a lobby alone.
export function expansionSource(roster, actor, room, message, loadGroup, now) {
  if (!modernHello(message) || !message.resumeRunId) return null;
  for(let mask=1;mask<(1<<roster.length)-1;mask++) {
    const subset=roster.filter((_,i)=>mask&(1<<i));if(!subset.includes(actor))continue;
    const group=loadGroup('g:'+subset.sort().join(':'));
    const prior=group?.runs?.[room];
    if(prior && !prior.ended && now-prior.touched<=2700000 && (prior.id===message.resumeRunId || verifiedResume(prior,actor,message)) && prior.visits?.[actor]===message.visitId)return prior;
  }
  return null;
}

// A new local visit may start a fresh epoch only after every recorded transport is gone.
// Same-visit reconnects retain their old state, even while alone.
export function freshDisconnectedVisit(run, actor, message, now) {
  return modernHello(message) && !message.resumeRunId && run.visits?.[actor]
    && run.visits[actor] !== message.visitId
    && !Object.values(run.connections).some(c => c.expires > now);
}
export function confirmedExpansionJoin(run, prior, actor, message, now) {
  return !!prior && !run.visits?.[actor] && run.created >= prior.created
    && Object.entries(run.connections).some(([member,c]) => member !== actor
      && c.expires > now && !run.departed[member]);
}

// A verified new host visit supersedes an old party epoch only when no modern
// participant remains connected to that epoch. Legacy joins alone cannot prove
// continuity, and a live modern visit must never be silently reset.
export function staleExpansionTarget(run, prior, actor, message, now) {
  return !!prior && prior.created > run.created && !!run.visits?.[actor]
    && run.visits[actor] !== message.visitId
    && !Object.entries(run.connections).some(([id,c]) => c.expires > now
      && !run.departed[id] && !!run.visits?.[id]);
}
