import { RequestError } from "./contract.js";
import { diagnostic } from "./diagnostics.js";

const FIVE_MINUTES = 300_000;
export const SOCKET_LIFETIME_MS = 10 * 60_000;
export const MAX_SERVICE_SOCKETS = 128;

// One bounded record per opaque UUID identity (not proof of ownership), in the global DO.
// No UUIDs, IPs, credentials, player queries or lobby names are stored here.
export class AccountLimits {
  constructor(sql) {
    this.sql = sql;
    this.lastCleanup = 0;
    this.denials = new Map();
    sql.exec(`CREATE TABLE IF NOT EXISTS account_limits (
      subject TEXT PRIMARY KEY, payload TEXT NOT NULL, expires INTEGER NOT NULL);
      CREATE INDEX IF NOT EXISTS account_limits_expiry ON account_limits(expires);
      CREATE TABLE IF NOT EXISTS abuse_counts (reason TEXT PRIMARY KEY, count INTEGER NOT NULL);
      CREATE TABLE IF NOT EXISTS service_socket_leases (id TEXT PRIMARY KEY, subject TEXT NOT NULL, expires INTEGER NOT NULL);
      CREATE INDEX IF NOT EXISTS service_socket_expiry ON service_socket_leases(expires);
      DROP INDEX IF EXISTS service_socket_subject;
      CREATE TABLE IF NOT EXISTS service_limit_schema (version INTEGER PRIMARY KEY);`);
    // Preserve already-issued socket leases when rolling this guard out to a live service.
    if (!sql.exec('SELECT version FROM service_limit_schema WHERE version=1').toArray().length) {
      sql.exec(`INSERT OR IGNORE INTO service_socket_leases(id,subject,expires)
        SELECT json_extract(j.value,'$.id'), a.subject, json_extract(j.value,'$.expiresAt')
        FROM account_limits a, json_each(a.payload,'$.leases') j
        WHERE json_extract(j.value,'$.expiresAt') > ?`, Date.now());
      sql.exec('INSERT INTO service_limit_schema(version) VALUES(1)');
    }
  }

  change(subject, operation, now = Date.now()) {
    if (typeof subject !== "string" || !/^[A-Za-z0-9_-]{32,128}$/.test(subject))
      throw new RequestError(401, "unauthorized", "Minecraft authentication is required");
    if (now - this.lastCleanup >= 60_000) {
      this.sql.exec("DELETE FROM account_limits WHERE subject IN (SELECT subject FROM account_limits WHERE expires <= ? LIMIT 128)", now);
      this.sql.exec('DELETE FROM service_socket_leases WHERE id IN (SELECT id FROM service_socket_leases WHERE expires <= ? LIMIT 128)',now);
      this.lastCleanup = now;
    }
    const row = this.sql.exec("SELECT payload FROM account_limits WHERE subject = ?", subject).toArray()[0];
    const state = row ? JSON.parse(row.payload) : {};
    const result = operation(state, now);
    const encoded = JSON.stringify(state);
    if (encoded !== (row?.payload ?? '{}')) this.sql.exec(`INSERT INTO account_limits(subject, payload, expires) VALUES(?, ?, ?)
      ON CONFLICT(subject) DO UPDATE SET payload=excluded.payload, expires=excluded.expires`,
      subject, encoded, now + SOCKET_LIFETIME_MS + FIVE_MINUTES);
    if (result.error) {
      diagnostic('account-limit', {reason:result.error,status:429});
      // Bounded diagnostic logs already record denials. Never spend database
      // quota just to count rejected traffic; retain the legacy table untouched.
      throw new RequestError(429, "rate_limited", "SafariUtils account allowance temporarily exhausted", result.retryAfterSeconds ?? 60, result.error);
    }
    return result;
  }

  upstream(subject) { return this.change(subject, (state, now) => {
    state.upstream = (state.upstream ?? []).filter(time => time > now - FIVE_MINUTES);
    if (state.upstream.length >= 24) return { error: "upstream-account" };
    state.upstream.push(now);
    return {};
  }); }

  connect(subject) { return this.change(subject, (state, now) => {
    if ((state.syncBlockedUntil ?? 0) > now) return { error: "sync-cooldown", retryAfterSeconds:(state.syncBlockedUntil-now)/1000 };
    const denied = (reason, retryAfterSeconds = 60) => {
      if (this.denials.size >= 4096) {
        for (const [key,value] of this.denials) if (value.until <= now) this.denials.delete(key);
        if (this.denials.size >= 4096) this.denials.delete(this.denials.keys().next().value);
      }
      const previous=this.denials.get(subject);
      const value=previous?.until>now ? previous : {until:now+60000,count:0};
      value.count++;this.denials.set(subject,value);
      if (value.count >= 10) {state.syncBlockedUntil=now+60000;this.denials.delete(subject);}
      return { error: reason, retryAfterSeconds };
    };
    state.connects = (state.connects ?? []).filter(time => time > now - 60_000);
    // The indexed table is authoritative, including leases migrated from older JSON.
    delete state.leases;
    if (state.connects.length >= 6) return denied("sync-reconnect", (state.connects[0]+60000-now)/1000);
    if (state.connects.length && now - state.connects.at(-1) < 2000)
      return denied("sync-reconnect", (state.connects.at(-1)+2000-now)/1000);
    const own=this.sql.exec('SELECT count(*) AS n FROM service_socket_leases WHERE subject=? AND expires>?',subject,now).toArray()[0].n;
    if (own >= 2) return denied("sync-concurrent");
    const active = this.sql.exec('SELECT count(*) AS n FROM service_socket_leases WHERE expires>?',now).toArray()[0].n;
    if (active >= MAX_SERVICE_SOCKETS) return {error:'sync-global'};
    const lease = { id: crypto.randomUUID(), expiresAt: now + SOCKET_LIFETIME_MS };
    this.sql.exec('INSERT INTO service_socket_leases(id,subject,expires) VALUES(?,?,?)',lease.id,subject,lease.expiresAt);
    state.connects.push(now);
    return lease;
  }); }

  renew(subject, id, now = Date.now()) {
    const lease=this.sql.exec('SELECT expires FROM service_socket_leases WHERE id=? AND subject=?',id,subject).toArray()[0];
    if(!lease || lease.expires<=now)throw new RequestError(401,'expired_lease','Reconnect to party sync');
    // Early repeats are idempotent and cannot turn into a write heartbeat.
    if(lease.expires-now>120000)return {id,expiresAt:lease.expires};
    const expiresAt=now+SOCKET_LIFETIME_MS;
    this.sql.exec('UPDATE service_socket_leases SET expires=? WHERE id=? AND subject=?',expiresAt,id,subject);
    return {id,expiresAt};
  }

  release(subject, id) {
    if (typeof subject !== "string" || !/^[A-Za-z0-9_-]{32,128}$/.test(subject))
      throw new RequestError(401, "unauthorized", "Minecraft authentication is required");
    this.sql.exec('DELETE FROM service_socket_leases WHERE id=? AND subject=?',id,subject);
    return {};
  }
}
