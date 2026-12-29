import { validRunFields, modernHello } from "./run-sync.js";
// Shared wire order and deterministic allocation. No network, clock, or storage dependencies.
// Allow a late arrival to finish loading and advertise its assignment display before chat.
export const ASSIGNMENT_NOTICE_GRACE_MS = 2000;
export const BIOMES = ["FOREST", "CAVERN", "ICY", "HAUNTED"];
const DEFAULT_ORDER = ["ICY","FOREST","HAUNTED","CAVERN"];
export const validPreference = value => Array.isArray(value) && value.length === 4 && new Set(value).size === 4 && value.every(v=>BIOMES.includes(v));
export const uuid = value => typeof value === "string" && /^[0-9a-f]{32}$/.test(value);
export const biome = value => BIOMES.includes(value);
export function javaHash(text) {
  let hash = 0;
  for (let i = 0; i < text.length; i++) hash = (Math.imul(hash, 31) + text.charCodeAt(i)) | 0;
  return hash;
}
const identityOrder = (a, b) => javaHash(a) - javaHash(b) || a.localeCompare(b);
export function newRun(id, room, roster, now) {
  return { id, room, roster, created: now, touched: now, revision: 0, reports: {}, present: {},
    connections: {}, displayed: {}, ticketed: {}, participants: {}, departed: {}, ended: false, assignments: {}, assignedAt: {}, notificationReady: {}, acknowledged: {}, leader: null,
    firstReport: null, thresholdAt: null, initialDone: false, lateAt: null, conflict: false };
}
export function updateRun(run, actor, message, connection, now) {
  run.displayed ??= {}; run.ticketed ??= {};
  // A finalized assignment already delivered to a display stays known during lease renewal.
  const previous = run.connections[actor];
  if (previous?.display && run.assignments[actor]) run.displayed[actor] = true;
  if (message.action === "hello") {
    if (message.display) (run.assignmentClients ??= {})[actor] = true;
    if (validPreference(message.hotspotPreference)) (run.preferences ??= {})[actor] = message.hotspotPreference;
    for (const key of ["birdFood","shiningCoins"]) {
      const count = message.startingItems?.[key];
      if (Number.isSafeInteger(count) && count >= 0) ((run.grants ??= {})[actor] ??= {})[key] ??= count;
    }
    run.participants[actor] = true; delete run.departed[actor];
    run.connections[actor] = { id: connection.id, expires: connection.expires, display: message.display };
    if (message.canAnnounce !== undefined) {
      run.announcerMode = true;
      (run.announcerClients ??= {})[actor] = message.canAnnounce;
    } else if (run.announcerClients) delete run.announcerClients[actor];
    run.present[actor] = true;
    run.ticketed[actor] = message.ticketed === true || !!run.reports[actor];
    if (modernHello(message)) { run.visits ??= {}; run.visits[actor] = message.visitId; }
    if (message.leader) run.leader = actor;
    else if (run.leader === actor) run.leader = null;
    for (const member of message.present ?? []) if (run.roster.includes(member) && !run.departed[member]) run.present[member] = true;
    // Imported fallback/backend assignments are irrevocable. Never silently resolve conflicts.
    const imported = message.locked ?? {};
    const proposed = { ...run.assignments };
    for (const [member, destination] of Object.entries(imported)) {
      if (!run.roster.includes(member)) continue;
      if (proposed[member] && proposed[member] !== destination || Object.entries(proposed)
        .some(([other, value]) => other !== member && value === destination)) { run.conflict = true; continue; }
      proposed[member] = destination;
    }
    if (!run.conflict) for (const [member, destination] of Object.entries(proposed)) {
      if (!run.assignments[member]) { run.assignments[member] = destination; run.assignedAt[member] = now; }
    }
  } else if (message.action === "report") {
    // Observed chat may supply another member's report, but only confirmed attendance is assignable.
    if (!run.reports[message.player]) {
      run.reports[message.player] = message.biome;
      run.ticketed[message.player] = true;
    }
  } else if (message.action === "ack" && announcementAuthority(run) === actor && activeAnnouncer(run,actor,now)) {
    const member = run.roster.find(value => notificationId(run, value) === message.id);
    if (member && run.assignments[member]) run.acknowledged[member] = true;
  } else if (message.action === "leave") {
    if (run.connections[actor]?.id === connection.id) {
      run.departed[actor] = true; delete run.present[actor]; delete run.connections[actor];
      run.ended = Object.keys(run.present).length === 0
        && Object.keys(run.participants).every(member => run.departed[member]);
    }
  } else if (message.action === "close") {
    if (run.connections[actor]?.id === connection.id) delete run.connections[actor];
  }
  const count = Object.keys(run.reports).filter(member => eligible(run, member)).length;
  if (count && run.firstReport === null) run.firstReport = now;
  if (count >= Math.min(3, run.roster.length) && run.thresholdAt === null) run.thresholdAt = now;
  if (run.initialDone && run.roster.some(member => eligible(run, member) && !run.assignments[member])
      && run.lateAt === null) run.lateAt = now + 250;
  run.touched = now;
}
function eligible(run, member) {
  return run.present[member] && !run.departed[member] && run.ticketed?.[member] === true;
}
function rememberDisplays(run, now) {
  run.displayed ??= {};
  for (const member of Object.keys(run.assignments)) {
    const target = run.connections[member];
    if (target?.display && target.expires > now && eligible(run, member)) run.displayed[member] = true;
  }
}
export function advance(run, wins, now) {
  if (run.conflict || run.ended) return;
  electAnnouncer(run, now);
  for (const member of Object.keys(run.assignments))
    if (now >= run.assignedAt[member] + ASSIGNMENT_NOTICE_GRACE_MS) run.notificationReady[member] = true;
  rememberDisplays(run, now);
  const initialAt = deadline(run);
  if (!run.initialDone && initialAt !== null && now >= initialAt) {
    allocate(run, wins, now); run.initialDone = true; run.lateAt = null;
  } else if (run.initialDone && run.lateAt !== null && now >= run.lateAt) {
    allocate(run, wins, now); run.lateAt = null;
  }
  rememberDisplays(run, now);
}
export function announcementAuthority(run) {
  return run.announcerMode ? (run.announcerFrozen ? run.announcer : null) : run.leader;
}
function activeAnnouncer(run,id,now) {
  return run.connections[id]?.expires > now && !run.departed[id]
    && (run.announcerClients?.[id] === undefined || run.announcerClients[id] === true && eligible(run,id));
}
function electAnnouncer(run, now) {
  if (!run.announcerMode || run.announcerFrozen || !Object.values(run.assignedAt).some(at => now >= at + ASSIGNMENT_NOTICE_GRACE_MS)) return;
  const live = id => run.connections[id]?.expires > now && !run.departed[id];
  const candidates = run.roster.filter(id => live(id) && eligible(run,id) && run.announcerClients?.[id] === true).sort();
  // A legacy leader cannot interpret the new role. Reserve its existing authority.
  const legacyLeader = run.leader && live(run.leader) && run.announcerClients?.[run.leader] === undefined;
  run.announcer = legacyLeader ? run.leader : candidates.includes(run.previousAnnouncer) ? run.previousAnnouncer
    : candidates.includes(run.leader) ? run.leader : candidates[0] ?? null;
  run.announcerFrozen = true;
  run.announcerSelectedAt = now;
}
function deadline(run) {
  if (run.firstReport === null) return null;
  return run.roster.filter(member => !run.departed[member]).every(member => eligible(run, member) && run.reports[member])
    ? run.touched : run.firstReport + 30000;
}
function allocate(run, wins, now) {
  const candidates = run.roster.filter(member => eligible(run, member) && !run.assignments[member]);
  const available = BIOMES.filter(value => !Object.values(run.assignments).includes(value));
  const selected = {};
  for (const destination of available) {
    const claimants = candidates.filter(member => run.reports[member] === destination);
    if (!claimants.length) continue;
    const minWins = Math.min(...claimants.map(id => wins[id] ?? 0));
    const tied = claimants.filter(id => (wins[id] ?? 0) === minWins);
    const clients = tied.filter(id => run.assignmentClients?.[id]);
    const contenders = clients.length ? clients : tied;
    const key = destination === "FOREST" ? "birdFood" : destination === "HAUNTED" ? "shiningCoins" : null;
    const useGrant = clients.length && key && clients.every(id => run.grants?.[id]?.[key] !== undefined);
    const rank = id => (run.preferences?.[id] ?? DEFAULT_ORDER).indexOf(destination);
    contenders.sort((a,b) => (useGrant && run.grants[b][key]-run.grants[a][key])
      || (clients.length && rank(a)-rank(b)) || (a < b ? 1 : -1));
    if (contenders.length) selected[contenders[0]] = destination;
  }
  const displaced = candidates.filter(member => !selected[member]).sort(identityOrder);
  for (const destination of available.filter(value => !Object.values(selected).includes(value))) {
    const member = displaced.shift(); if (member) selected[member] = destination;
  }
  for (const [member, destination] of Object.entries(selected)) {
    run.assignments[member] = destination; run.assignedAt[member] = now;
    if (run.reports[member] === destination) wins[member] = Math.min(1000000, (wins[member] ?? 0) + 1);
  }
}
export function notificationId(run, member) { return run.id + ":" + member; }
export function snapshot(run, wins, now) {
  const notifications = [];
  const announcer = announcementAuthority(run);
  if (!run.conflict && !run.ended && activeAnnouncer(run,announcer,now)) for (const [member, destination] of Object.entries(run.assignments)) {
    const target = run.connections[member];
    if (eligible(run, member) && !run.displayed?.[member] && !run.acknowledged[member]
        && now >= run.assignedAt[member] + ASSIGNMENT_NOTICE_GRACE_MS && !(target?.display && target.expires > now))
      notifications.push({ id: notificationId(run, member), player: member, biome: destination });
  }
  return { version: 1, run: run.id, revision: run.revision, assignments: run.assignments, fairness: wins,
    leader: run.leader, announcer, notifications, conflict: run.conflict, initialDone: run.initialDone, reports: {...run.reports} };
}
export function nextDeadline(run, now) {
  if (run.conflict || run.ended) return null;
  const times = [];
  if (!run.initialDone && deadline(run) !== null) times.push(deadline(run));
  if (run.lateAt !== null) times.push(run.lateAt);
  for (const member of Object.keys(run.assignments)) {
    const at = run.assignedAt[member] + ASSIGNMENT_NOTICE_GRACE_MS;
    if (!run.acknowledged[member] && !run.notificationReady[member]) times.push(at);
  }
  return times.length ? Math.max(now + 1, Math.min(...times)) : null;
}
export function validHotspotMessage(value, roster) {
  if (!value || typeof value !== "object" || value.version !== 1 || !validRunFields(value)) return false;
  if (value.action === "hello") return typeof value.display === "boolean" && typeof value.leader === "boolean"
    && (value.canAnnounce === undefined || typeof value.canAnnounce === "boolean")
    && (value.ticketed === undefined || typeof value.ticketed === "boolean")
    && Array.isArray(value.present) && value.present.length <= 4 && new Set(value.present).size === value.present.length
    && value.present.every(member => roster.includes(member))
    && value.locked && typeof value.locked === "object" && !Array.isArray(value.locked)
    && Object.keys(value.locked).length <= 4
    && Object.entries(value.locked).every(([member, destination]) => roster.includes(member) && biome(destination));
  if (value.action === "report") return roster.includes(value.player) && biome(value.biome);
  if (value.action === "leave") return true;
  return value.action === "ack" && typeof value.id === "string" && value.id.length <= 100;
}
