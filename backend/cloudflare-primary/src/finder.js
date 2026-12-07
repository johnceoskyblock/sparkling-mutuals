// SM Party Finder reference aa4a107; see FINDER_LICENSE_NOTICE.md and repository LICENSE.
import { issueToken, verifyToken } from "./finder-auth.js";
import { FinderStore, FinderError, need, name, id, obj, parseDraft } from "./finder-model.js";
import { verifyFinderIdentity } from './finder-identity.js';
import { CounterReservations } from './counter-reservations.js';
const json = (v, status = 200) => Response.json(v, { status, headers: { "Cache-Control": "no-store" } });
const prefix = "/v1/party-finder";
async function requestBody(req, limit = 4096) {
  const reader = req.body?.getReader();
  if (!reader) return {};
  const parts = [];
  let size = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      size += value.length;
      need(size <= limit);
      parts.push(value);
    }
  } finally {
    await reader.cancel();
  }
  const bytes = new Uint8Array(size);
  let offset = 0;
  for (const part of parts) {
    bytes.set(part, offset);
    offset += part.length;
  }
  return obj(JSON.parse(new TextDecoder().decode(bytes)));
}
class PartyFinder {
  store;
  version = 0;
  constructor(ctx, env) {
    this.ctx = ctx;
    this.env = env;
    ctx.storage.sql.exec("CREATE TABLE IF NOT EXISTS finder_state (id INTEGER PRIMARY KEY, value TEXT NOT NULL)");
    ctx.storage.sql.exec("CREATE TABLE IF NOT EXISTS finder_challenges (id TEXT PRIMARY KEY, expires INTEGER NOT NULL)");
    ctx.storage.sql.exec("CREATE TABLE IF NOT EXISTS finder_profile_challenges (id TEXT PRIMARY KEY, nonce TEXT NOT NULL, origin TEXT NOT NULL, expires INTEGER NOT NULL)");
    ctx.storage.sql.exec("CREATE TABLE IF NOT EXISTS finder_budgets (id TEXT PRIMARY KEY, expires INTEGER NOT NULL, count INTEGER NOT NULL)");
    ctx.storage.sql.exec("CREATE TABLE IF NOT EXISTS finder_names (id TEXT PRIMARY KEY, name TEXT NOT NULL, expires INTEGER NOT NULL)");
    const raw = ctx.storage.sql.exec("SELECT value FROM finder_state WHERE id=1").toArray()[0];
    this.store = new FinderStore(raw ? JSON.parse(raw.value) : void 0);
    this.version = raw ? JSON.parse(raw.value).version ?? 0 : 0;
    this.persisted = raw?.value;
    this.visible = this.visibleState();
    this.counters = new CounterReservations(ctx.storage.sql);
    this.cleanupAt = 0;
    this.alarmQueue = Promise.resolve();
  }
  budget(key, limit, window, now) {
    need(this.counters.take(key,limit,window,now), "rate_limited");
  }
  visibleState() {
    return JSON.stringify({listings:this.store.listings.map(({updated,...row})=>row).sort((a,b)=>a.id.localeCompare(b.id)),
      joins:[...this.store.joins].sort((a,b)=>a.id.localeCompare(b.id))});
  }
  save(notify = true) {
    const visible=this.visibleState(),changed=visible!==this.visible;
    if(changed)this.version++;
    const encoded=JSON.stringify({...this.store.snapshot(),version:this.version});
    if(encoded!==this.persisted){
      this.ctx.storage.sql.exec("INSERT INTO finder_state VALUES(1,?) ON CONFLICT(id) DO UPDATE SET value=excluded.value",encoded);
      this.persisted=encoded;
    }
    this.visible=visible;
    this.schedule();
    if(notify&&changed)this.broadcast();
  }
  expire(now) {
    this.store.prune(now);
    if(this.visibleState()!==this.visible)this.save();
  }
  schedule() {
    const operation=this.alarmQueue.then(async()=>{
      const deadlines=this.store.listings.map(p=>p.updated+120000).concat(this.store.joins.map(r=>r.expires),
        this.ctx.getWebSockets().filter(ws=>ws.readyState===1).map(ws=>ws.deserializeAttachment()?.expires).filter(Number.isFinite));
      const next=deadlines.length?Math.max(Date.now()+1,Math.min(...deadlines)):Infinity;
      const old=await this.ctx.storage.getAlarm();
      // Keep an already scheduled earlier wake: it will recheck the persisted TTL.
      // Extending a heartbeat must not turn into another alarm write every 30 seconds.
      if(Number.isFinite(next)){if(old===null||old<=Date.now()||old>next)await this.ctx.storage.setAlarm(next);}
      else if(old!==null)await this.ctx.storage.deleteAlarm();
    });
    this.alarmQueue=operation.catch(()=>{});this.ctx.waitUntil(operation);
  }
  alarm() {
    const now=Date.now();this.expire(now);
    for(const ws of this.ctx.getWebSockets())if(ws.deserializeAttachment()?.expires<=now)ws.close(1008,"Session expired");
    this.schedule();
  }
  state(self, now) {
    return { parties: this.store.listings, requests: this.store.joins.filter(r=>r.host===self||r.guest===self), self, version: this.version,
      capabilities: ["socket-join-v1", "listing-requirements-v1", "finder-snapshot-events-v1"],
      events:{heartbeatMillis:15000,staleMillis:45000,reconcileMillis:60000},serverTime:now };
  }
  broadcast() {
    for (const ws of this.ctx.getWebSockets()) {
      const a = ws.deserializeAttachment();
      try {
        if (a.expires <= Date.now()) ws.close(1008, "Session expired");
        else ws.send(JSON.stringify(this.state(a.self, Date.now())));
      } catch {
        ws.close(1011, "Reconnect");
      }
    }
  }
  async verifiedProfile(username, serverId) {
    const response = await fetch("https://sessionserver.mojang.com/session/minecraft/hasJoined?username=" + encodeURIComponent(username) + "&serverId=" + serverId, { signal: AbortSignal.timeout(1e4) });
    need(response.ok && response.status !== 204, "session_unverified");
    return obj(await response.json());
  }
  async fetch(req) {
    const now = Date.now(), url = new URL(req.url), path = url.pathname.slice(prefix.length);
    try {
      need(this.env.FINDER_ENABLED === "true", "finder_not_deployed");
      need(this.env.FINDER_TOKEN_SECRET?.length >= 32, "not_configured");
      this.expire(now);
      const hash = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(this.env.FINDER_TOKEN_SECRET + ":finder:" + (req.headers.get("CF-Connecting-IP") ?? "local")));
      this.budget("ip:" + Array.from(new Uint8Array(hash)).join("."), 180, 6e4, now);
      if(now>=this.cleanupAt){
        for(const table of ['finder_challenges','finder_profile_challenges','finder_names'])
          this.ctx.storage.sql.exec(`DELETE FROM ${table} WHERE id IN (SELECT id FROM ${table} WHERE expires<=? LIMIT 128)`,now);
        this.cleanupAt=now+60000;
      }
      let body = {};
      if (req.method === "POST") body = await requestBody(req, path === '/auth/profile' ? 16384 : 4096);
      if (path === "/auth/start" && req.method === "POST") {
        this.budget("auth-start", 300, 6e4, now);
        need(body.method === undefined || body.method === 'profile-key-v1');
        if (body.method === 'profile-key-v1') {
          const challengeId = crypto.randomUUID().replaceAll('-', '');
          const nonce = crypto.randomUUID().replaceAll('-', '') + crypto.randomUUID().replaceAll('-', '');
          const origin = url.origin + prefix, expiresAt = now + 60000;
          this.ctx.storage.sql.exec('INSERT INTO finder_profile_challenges VALUES(?,?,?,?)', challengeId, nonce, origin, expiresAt);
          return json({method:'profile-key-v1',challengeId,nonce,origin,expiresAt});
        }
        const serverId = crypto.randomUUID().replaceAll("-", "");
        this.ctx.storage.sql.exec("INSERT INTO finder_challenges VALUES(?,?)", serverId, now + 6e4);
        return json({ serverId });
      }
      if (path === '/auth/profile' && req.method === 'POST') {
        const challengeId = id(body.challengeId);
        const stored = this.ctx.storage.sql.exec('SELECT nonce,origin,expires FROM finder_profile_challenges WHERE id=?',challengeId).toArray()[0];
        need(stored && stored.expires > now,'challenge_expired');
        // No await between selection and deletion: concurrent attempts cannot reuse this challenge.
        this.ctx.storage.sql.exec('DELETE FROM finder_profile_challenges WHERE id=?',challengeId);
        need(stored.origin === url.origin + prefix,'invalid_profile_proof');
        const identity = await verifyFinderIdentity(body,{id:challengeId,nonce:stored.nonce,origin:stored.origin,expiresAt:stored.expires},now);
        const finishedAt = Date.now();
        need(stored.expires > finishedAt && identity.expiresAt > finishedAt,'challenge_expired');
        this.ctx.storage.sql.exec('INSERT INTO finder_names VALUES(?,?,?) ON CONFLICT(id) DO UPDATE SET name=excluded.name,expires=excluded.expires',identity.id,identity.name,identity.expiresAt);
        return json({token:await issueToken(identity.id,this.env.FINDER_TOKEN_SECRET,url.origin+prefix,finishedAt,Math.min(identity.expiresAt,finishedAt+600000)),self:identity.id,name:identity.name,expiresAt:identity.expiresAt});
      }
      if (path === "/auth/finish" && req.method === "POST") {
        const username = name(body.name), serverId = id(body.serverId);
        const pending = this.ctx.storage.sql.exec("SELECT expires FROM finder_challenges WHERE id=?", serverId).toArray()[0];
        need(pending && pending.expires > now, "challenge_expired");
        this.ctx.storage.sql.exec("DELETE FROM finder_challenges WHERE id=?", serverId);
        const profile = await this.verifiedProfile(username, serverId);
        const self2 = id(profile.id), canonical = name(profile.name);
        need(canonical.toLowerCase() === username.toLowerCase(), "session_unverified");
        this.ctx.storage.sql.exec("INSERT INTO finder_names VALUES(?,?,?) ON CONFLICT(id) DO UPDATE SET name=excluded.name,expires=excluded.expires", self2, canonical, now + 6e5);
        return json({ token: await issueToken(self2, this.env.FINDER_TOKEN_SECRET, url.origin + prefix, now), self: self2, name: canonical, expiresInSeconds: 600 });
      }
      const self = await verifyToken((req.headers.get("Authorization") ?? "").replace(/^Bearer /, ""), this.env.FINDER_TOKEN_SECRET, url.origin + prefix, now).catch(() => {
        throw new FinderError("unauthorized");
      });
      const identity = this.ctx.storage.sql.exec("SELECT name,expires FROM finder_names WHERE id=?", self).toArray()[0];
      need(identity && identity.expires > now, "unauthorized");
      this.budget("account:" + self, 90, 6e4, now);
      if (path === "/events" && req.headers.get("Upgrade")?.toLowerCase() === "websocket") {
        for (const old of this.ctx.getWebSockets(self)) old.close(1e3, "Replaced");
        const pair = new WebSocketPair();
        this.ctx.acceptWebSocket(pair[1], [self]);
        pair[1].serializeAttachment({ self, expires: identity.expires });
        pair[1].send(JSON.stringify(this.state(self, now)));
        this.schedule();
        return new Response(null, { status: 101, webSocket: pair[0] });
      }
      if (path === "/state" && req.method === "GET") return json(this.state(self, now));
      need(req.method === "POST");
      let result = {};
      if (path === "/publish") result = this.store.publish(self, identity.name, parseDraft(body), now);
      else if (path === "/remove") this.store.remove(self);
      else if (path === "/join") result = this.store.join(self, identity.name, id(body.host), now);
      else if (path === "/invited") result = this.store.invited(self, String(body.request), now);
      else if (path === "/cancel") this.store.cancel(self, String(body.request));
      else throw new FinderError("not_found");
      this.save();
      return json({ ...obj(result), stateVersion: this.version });
    } catch (e) {
      const code = e instanceof FinderError ? e.code : "invalid_request";
      return json({ error: code }, code === "unauthorized" ? 401 : code === "rate_limited" ? 429 : code === "finder_not_deployed" ? 503 : 400);
    }
  }
  webSocketMessage(ws, message) {
    if (typeof message === "string" && message !== "ping" && message.length <= 4096) {
      let requestId;
      try {
        const body = obj(JSON.parse(message));
        need(body.type === 'join');
        requestId = id(body.requestId);
        const a = ws.deserializeAttachment(), now = Date.now();
        this.expire(now);
        need(a && a.expires > now, 'unauthorized');
        const identity = this.ctx.storage.sql.exec("SELECT name,expires FROM finder_names WHERE id=?", a.self).toArray()[0];
        need(identity && identity.expires > now, 'unauthorized');
        this.budget('account:' + a.self, 90, 6e4, now);
        const request = this.store.join(a.self, identity.name, id(body.host), now);
        this.save(false);
        try { ws.send(JSON.stringify({type:'join-result',requestId,request,stateVersion:this.version})); }
        finally { this.broadcast(); }
      } catch (e) {
        if (requestId) try { ws.send(JSON.stringify({type:'join-result',requestId,error:e instanceof FinderError ? e.code : 'invalid_request'})); } catch {}
      }
      return;
    }
    if (message === "ping") try {
      this.expire(Date.now());
      const a = ws.deserializeAttachment();
      if (a.expires <= Date.now()) ws.close(1008, "Session expired");
      else if ((a.nextPing ?? 0) <= Date.now()) {
        a.nextPing = Date.now() + 5e3;
        ws.serializeAttachment(a);
        ws.send(JSON.stringify(this.state(a.self, Date.now())));
      }
    } catch {
      ws.close(1011, "Reconnect");
    }
  }
  webSocketClose(ws) {
    ws.close(1e3, "Closed");
    this.schedule();
  }
}
export {
  PartyFinder
};
