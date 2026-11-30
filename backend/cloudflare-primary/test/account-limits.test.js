import test from "node:test";
import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import { AccountLimits, MAX_SERVICE_SOCKETS } from "../src/account-limits.js";


function fixture() {
  const db = new DatabaseSync(":memory:");
  // Cloudflare exec executes immediately, including INSERT/DELETE without toArray().
  const sql = { exec: (query, ...args) => {
    if (!args.length && query.includes("CREATE TABLE")) { db.exec(query); return { toArray: () => [] }; }
    const rows = db.prepare(query).all(...args);
    return { toArray: () => rows };
  } };
  return { db, sql, guard: new AccountLimits(sql) };
}
const a = "a".repeat(43), b = "b".repeat(43);

test('global sockets survive guard restart, cannot be bypassed by rotating identities, release by owner only',()=>{
  const {guard,sql,db}=fixture();
  try {
    const leases=[];
    for(let i=0;i<MAX_SERVICE_SOCKETS;i++) leases.push(guard.connect(String(i).padStart(43,'a')));
    assert.throws(()=>new AccountLimits(sql).connect(b),e=>e.status===429);
    guard.release(b,leases[0].id);
    assert.throws(()=>guard.connect(b),e=>e.status===429);
    guard.release('0'.padStart(43,'a'),leases[0].id);
    guard.connect(b);
    assert.equal(db.prepare('SELECT count(*) AS n FROM service_socket_leases').get().n,MAX_SERVICE_SOCKETS);
  } finally {db.close();}
});

test('live legacy socket leases are migrated once and remain counted',()=>{
  const {sql,db}=fixture();
  try {
    const lease={id:'00000000-0000-0000-0000-000000000001',expiresAt:Date.now()+600000};
    db.prepare('INSERT INTO account_limits(subject,payload,expires) VALUES(?,?,?)').run(a,JSON.stringify({leases:[lease]}),Date.now()+900000);
    db.exec('DELETE FROM service_limit_schema');
    const migrated=new AccountLimits(sql);
    assert.equal(db.prepare('SELECT count(*) AS n FROM service_socket_leases').get().n,1);
    migrated.release(a,lease.id);
    new AccountLimits(sql);
    assert.equal(db.prepare('SELECT count(*) AS n FROM service_socket_leases').get().n,0);
  } finally {db.close();}
});

test("repeated sync abuse earns a bounded cooldown without blocking another account", () => {
  const { guard, db } = fixture();
  const original = Date.now;
  let now = 1000000;
  Date.now = () => now;
  try {
    const lease = guard.connect(a);
    for (let i = 0; i < 30; i++) assert.throws(() => guard.connect(a));
    guard.release(a, lease.id);
    now += 3000;
    assert.throws(() => guard.connect(a));
    guard.connect(b);
    const state = JSON.parse(db.prepare("SELECT payload FROM account_limits WHERE subject=?").get(a).payload);
    assert.ok(state.syncBlockedUntil > now);
    assert.equal(state.syncViolations, undefined);
    now += 60001;
    guard.connect(a);
  } finally { Date.now = original; db.close(); }
});

test("persistent account cost budget isolates accounts and expires without fixed-window bursts", () => {
  const { guard, sql, db } = fixture();
  const original = Date.now;
  let now = 1000000;
  Date.now = () => now;
  try {
    for (let i = 0; i < 24; i++) guard.upstream(a);
    assert.throws(() => guard.upstream(a), error => error.status === 429);
    new AccountLimits(sql).upstream(b);
    assert.throws(() => new AccountLimits(sql).upstream(a), error => error.status === 429);
    now += 299999;
    assert.throws(() => guard.upstream(a));
    now++;
    guard.upstream(a);
    assert.equal(db.prepare("SELECT count FROM abuse_counts WHERE reason='upstream-account'").get(), undefined);
  } finally { Date.now = original; db.close(); }
});

test("sync leases cap accounts across rooms, release exactly once, and survive restart", () => {
  const { guard, sql, db } = fixture();
  const original = Date.now;
  let now = 1000000;
  Date.now = () => now;
  try {
    const first = guard.connect(a);
    assert.throws(() => guard.connect(a));
    now += 2000;
    const second = guard.connect(a);
    now += 2000;
    assert.throws(() => new AccountLimits(sql).connect(a));
    guard.connect(b);
    guard.release(a, first.id);
    guard.release(a, first.id); // Must not release the other lease.
    const third = guard.connect(a);
    now += 2000;
    assert.throws(() => guard.connect(a));
    guard.release(a, second.id);
    guard.release(a, third.id);
    for (let i = 0; i < 3; i++) { const lease = guard.connect(a); guard.release(a, lease.id); now += 2000; }
    assert.throws(() => guard.connect(a));
    now += 600001;
    guard.connect(a);
    assert.ok(db.prepare("SELECT count(*) AS n FROM account_limits").get().n <= 2);
  } finally { Date.now = original; db.close(); }
});

test('lease release does not read or rewrite account JSON and stale JSON cannot revive released leases',()=>{
 const {guard,sql,db}=fixture(),clock=Date.now;let now=1000000;Date.now=()=>now;
 try{
  const lease=guard.connect(a);
  const saved=db.prepare('SELECT payload FROM account_limits WHERE subject=?').get(a).payload;
  assert.equal(JSON.parse(saved).leases,undefined);
  let calls=[];const raw=sql.exec;sql.exec=(query,...args)=>{calls.push(query);return raw(query,...args);};
  guard.release(a,lease.id);
  assert.equal(calls.length,1);assert.match(calls[0],/^DELETE FROM service_socket_leases/);
  assert.equal(db.prepare('SELECT payload FROM account_limits WHERE subject=?').get(a).payload,saved);
  db.prepare('UPDATE account_limits SET payload=? WHERE subject=?').run(JSON.stringify({...JSON.parse(saved),leases:[lease,lease]}),a);
  now+=2000;new AccountLimits(sql).connect(a);
  assert.equal(db.prepare('SELECT count(*) AS n FROM service_socket_leases').get().n,1);
 }finally{Date.now=clock;db.close();}
});

test('lease renewal preserves ownership and admission, skips early writes and rejects expired leases',()=>{
 const {guard,db}=fixture();try {
  const lease=guard.connect(a),before=db.prepare('SELECT payload FROM account_limits WHERE subject=?').get(a).payload;
  assert.deepEqual(guard.renew(a,lease.id),lease);
  assert.throws(()=>guard.renew(b,lease.id),e=>e.status===401);
  const renewed=guard.renew(a,lease.id,lease.expiresAt-100000);
  assert.equal(renewed.expiresAt,lease.expiresAt+500000);
  assert.equal(db.prepare('SELECT payload FROM account_limits WHERE subject=?').get(a).payload,before);
  assert.throws(()=>guard.renew(a,lease.id,renewed.expiresAt),e=>e.status===401);
  guard.release(a,lease.id);assert.throws(()=>guard.renew(a,lease.id),e=>e.status===401);
 } finally {db.close();}
});
