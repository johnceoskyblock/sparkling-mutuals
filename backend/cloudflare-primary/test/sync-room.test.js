import assert from "node:assert/strict";
import test from "node:test";

import { allowMessage, sameRoster, validState, mergeSparkling, SyncRoom, canonicalLobbyId } from "../src/sync-room.js";

test('fallback notices reach only elected raw UUID, including legacy peers and replay aliases',()=>{
 const room=new SyncRoom({getWebSockets:()=>[]});
 const payload={run:'canonical',announcer:'a'.repeat(32),leader:'b'.repeat(32),notifications:[{id:'notice'}]};
 for(const [rawSelf,alias,expected] of [['a'.repeat(32),null,1],['b'.repeat(32),null,0],['a'.repeat(32),'alias',1]]){
  const sent=[],socket={deserializeAttachment:()=>({rawSelf,runId:'canonical',wireRun:alias}),send:s=>sent.push(JSON.parse(s))};
  room.deliver(socket,{type:'hotspots',payload});assert.equal(sent[0].payload.notifications.length,expected);
  assert.equal(sent[0].payload.leader,payload.leader);assert.equal(sent[0].payload.run,alias??'canonical');
 }
 assert.equal(payload.notifications.length,1,'recipient filtering must not mutate shared snapshot');
});

test("Sparkling relay isolates groups, deduplicates and retains a complete late-join snapshot", () => {
  const socket = (self, group) => ({
    attachment: { self, group, latest: {}, lastSequence: 0, lease: { expiresAt: Date.now() + 600000 } }, sent: [],
    deserializeAttachment() { return this.attachment; },
    serializeAttachment(value) { this.attachment = value; },
    send(value) { this.sent.push(JSON.parse(value)); },
    close() { assert.fail("unexpected close"); }
  });
  const a = socket("a", "party"), b = socket("b", "party"), outsider = socket("c", "other");
  const room = new SyncRoom({ getWebSockets: () => [a, b, outsider] });
  const send = (sequence, payload) => room.webSocketMessage(a, JSON.stringify({ sequence, kind: "S", payload }));
  send(1, "1,0,0,0");
  send(2, "1,0,0,0");
  assert.equal(b.sent.filter(value => value.type === "state").length, 1);
  assert.equal(outsider.sent.length, 0);
  send(3, "1,0,1,0");
  send(4, "2,0,0,0");
  assert.equal(a.attachment.latest.S.payload, "3,0,1,0");
  assert.equal(b.sent.at(-1).payload, "3,0,1,0");
  send(3, "8,0,0,0");
  assert.equal(a.attachment.latest.S.payload, "3,0,1,0");
});

test("bounded Sparkling snapshots retain terminal catches for late arrivals", () => {
  for (const payload of ["0,0,0,0", "1073741823,127,1073741823,127", "1,0,0,0"])
    assert.equal(validState({ sequence: 1, kind: "S", payload }), true);
  for (const payload of ["1,0,0", "-1,0,0,0", "0,128,0,0", "1073741824,0,0,0", ",0,0,0", "0,0,0,128"])
    assert.equal(validState({ sequence: 1, kind: "S", payload }), false);
  assert.equal(mergeSparkling("1,0,1,0", "2,0,0,0"), "3,0,1,0");
});

test("requires an exact complete roster independent of order", () => {
  const a = "a".repeat(43);
  const b = "b".repeat(43);
  const c = "c".repeat(43);
  assert.equal(sameRoster([a, b], [b, a]), true);
  assert.equal(sameRoster([a, b], [a, b, c]), false);
  assert.equal(sameRoster([a, b, c], [b, c]), false);
  assert.equal(sameRoster([a, b], [a, a]), false);
});

test("accepts only bounded protocol shapes", () => {
	const aggregate = () => Array.from({ length: 38 }, (_, index) => index === 33 ? "2" : "0");
  assert.equal(validState({ sequence: 1, kind: "A",
		payload: aggregate().join(",") }), true);
  assert.equal(validState({ sequence: 1, kind: "U", payload: "1,0,0,0,-1,0" }), true);
	assert.equal(validState({ sequence: 1, kind: "N", payload: "4097" }), true);
  assert.equal(validState({ sequence: 1, kind: "A", payload: "0,0" }), false);
  assert.equal(validState({ sequence: 1, kind: "U", payload: "1,2,3,4" }), false);
	assert.equal(validState({ sequence: 1, kind: "N", payload: "8192" }), false);
	assert.equal(validState({ sequence: 1, kind: "N", payload: "1,2,3" }), false);
	assert.equal(validState({ sequence: 1, kind: "A",
		payload: Array.from({ length: 38 }, (_, index) => index === 33 ? "2"
			: index === 34 ? "32" : "0").join(",") }), false);
	const impossibleCount = aggregate();
	impossibleCount[0] = "257";
	assert.equal(validState({ sequence: 1, kind: "A", payload: impossibleCount.join(",") }), false);
	const invalidBoolean = aggregate();
	invalidBoolean[25] = "2";
	assert.equal(validState({ sequence: 1, kind: "A", payload: invalidBoolean.join(",") }), false);
});

test("bounds sustained websocket messages per authenticated connection", () => {
  const attachment = { messageWindowStartedAt: 1_000, messagesInWindow: 0 };
  for (let count = 0; count < 40; count++) assert.equal(allowMessage(attachment, 1_100), true);
  assert.equal(allowMessage(attachment, 1_100), false);
  assert.equal(allowMessage(attachment, 11_001), true);
});

test("expired and closed sockets cannot send and alarms release idle account reservations", async () => {
  const releases = [], pending = [];
  let nextAlarm;
  const socket = expiresAt => ({
    attachment: { subject: "a".repeat(43), lease: { id: String(expiresAt), expiresAt }, latest: {} }, closed: 0,
    deserializeAttachment() { return this.attachment; }, serializeAttachment(value) { this.attachment = value; },
    close() { this.closed++; }, send() { assert.fail("expired socket cannot relay"); }
  });
  const expired = socket(Date.now() - 1), valid = socket(Date.now() + 10000);
  const env = { SYNC_ADMISSION: { idFromName: x => x, get: () => ({ fetch: async (_url, options) => {
    releases.push(JSON.parse(options.body)); return new Response(null, { status: 204 });
  } }) } };
  const room = new SyncRoom({ getWebSockets: () => [expired, valid], waitUntil: p => pending.push(p),
    storage: { list:async()=>new Map(), delete:async()=>{}, getAlarm:async()=>nextAlarm ?? null, setAlarm: async value => { nextAlarm = value; } } }, env);
  await room.alarm();
  room.webSocketMessage(expired, JSON.stringify({ sequence: 1, kind: "S", payload: "1,0,0,0" }));
  room.webSocketClose(expired, 1000, "ignored");
  await Promise.all(pending);
  assert.equal(expired.closed, 1);
  assert.equal(releases.length, 1);
  assert.equal(nextAlarm, valid.attachment.lease.expiresAt);
});


test("chat-only aggregate is retained without fanout; live observations and legacy clients still relay", () => {
  const socket = self => ({
    attachment: { self, group: "party", latest: {}, lastSequence: 0, lease: { expiresAt: Date.now() + 600000 } }, sent: [],
    deserializeAttachment() { return this.attachment; }, serializeAttachment(value) { this.attachment = value; },
    send(value) { this.sent.push(JSON.parse(value)); }, close() { assert.fail("unexpected close"); }
  });
  const a = socket("a"), b = socket("b");
  const room = new SyncRoom({ getWebSockets: () => [a, b] });
  const values = Array(38).fill(0); values[33] = 2;
  const send = (sequence, catchUpOnly) => room.webSocketMessage(a,
    JSON.stringify({ sequence, kind: "A", payload: values.join(","), ...(catchUpOnly === undefined ? {} : { catchUpOnly }) }));
  send(1);
  assert.equal(b.sent.length, 1);
  values[26] = values[27] = 1; // Doomspiral caught, public chat.
  send(2, true);
  assert.equal(b.sent.length, 1);
  assert.equal(a.attachment.latest.A.payload, values.join(","));
  assert.equal(a.attachment.latest.A.sequence, 2);
  assert.equal(a.attachment.latest.A.catchUpOnly, undefined); // Replayed as ordinary state.
  send(3, true);
  assert.equal(b.sent.length, 1);
  values[10] = 2; // Private inventory is live even when batched with a catch.
  send(4, false);
  assert.equal(b.sent.length, 2);
  assert.equal(b.sent.at(-1).payload, values.join(","));
  values[29] = 1;
  send(5); // Old clients without the hint retain their behavior.
  assert.equal(b.sent.length, 3);
  values[29] = 0;
  send(4, true); // Stale arrival cannot overwrite a terminal snapshot.
  assert.equal(a.attachment.latest.A.sequence, 5);
});

test("catch-up hint is restricted to aggregate snapshots", () => {
  const values = Array(38).fill(0); values[33] = 2;
  const state = { sequence: 1, kind: "A", payload: values.join(",") };
  for (const catchUpOnly of [true, false]) assert.equal(validState({ ...state, catchUpOnly }), true);
  for (const catchUpOnly of ["true", 1, null]) assert.equal(validState({ ...state, catchUpOnly }), false);
  assert.equal(validState({ sequence: 1, kind: "S", payload: "1,0,0,0", catchUpOnly: true }), false);
  assert.equal(validState({ sequence: 1, kind: "N", payload: "1", catchUpOnly: true }), false);
});

test("joining socket receives chat-only completion in its actual welcome replay", async () => {
  const originalPair = globalThis.WebSocketPair, originalResponse = globalThis.Response;
  const roster = ["a".repeat(43), "b".repeat(43)];
  const lease = { id: "12345678-1234-1234-1234-123456789012", expiresAt: Date.now() + 60000 };
  const values = Array(38).fill(0); values[33] = 2; values[27] = 1;
  const snapshot = { type: "state", kind: "A", sender: roster[0], sequence: 2, payload: values.join(",") };
  const existing = { deserializeAttachment: () => ({ self: roster[0], roster, lease, group: "party", latest: { A: snapshot } }) };
  const server = { sent: [], serializeAttachment(value) { this.attachment = value; },
    deserializeAttachment() { return this.attachment; }, send(value) { this.sent.push(JSON.parse(value)); } };
  const sockets = [existing];
  try {
    globalThis.WebSocketPair = class { constructor() { return { 0: {}, 1: server }; } };
    globalThis.Response = class { constructor(body, options) { Object.assign(this, options); } };
    const room = new SyncRoom({ getWebSockets: () => sockets, acceptWebSocket: s => sockets.push(s),
      storage: { get: async () => undefined, getAlarm: async () => null, setAlarm: async () => {} } });
    const response = await room.fetch(new Request("https://test/v1/sync", { headers: {
      upgrade: "websocket", "x-sync-metadata": JSON.stringify({ self: roster[1], roster,
        subject: "s".repeat(43), lease }) } }));
    assert.equal(response.status, 101);
    assert.equal(server.sent[0].type, "welcome");
    assert.deepEqual(server.sent[1], {type: "sparklings", payload: "0,0,0,0"});
    assert.deepEqual(server.sent[2], snapshot);
  } finally {
    globalThis.WebSocketPair = originalPair;
    globalThis.Response = originalResponse;
  }
});

test("presence tracks live connections and isolates party rooms", () => {
  const socket = (self, group, expired = false) => ({
    attachment: {self, group, lease: {expiresAt: Date.now() + (expired ? -1 : 60000)}}, sent: [],
    deserializeAttachment() { return this.attachment; },
    serializeAttachment(value) { this.attachment = value; },
    send(value) { this.sent.push(JSON.parse(value)); }, close() {}
  });
  const a = socket("a", "party"), b = socket("b", "party"), expired = socket("c", "party", true), outsider = socket("d", "else");
  const room = new SyncRoom({getWebSockets: () => [a,b,expired,outsider]});
  room.publishPresence("party");
  assert.deepEqual(a.sent.at(-1), {type:"presence", members:["a","b"]});
  assert.equal(outsider.sent.length, 0);
  assert.equal(expired.sent.length, 0);
  room.webSocketClose(b, 1000, "closed");
  assert.deepEqual(a.sent.at(-1).members, ["a"]);
  const count = a.sent.length;
  room.webSocketClose(b, 1000, "repeat");
  assert.equal(a.sent.length, count);
});


test("aggregate v3 appends held coins while retaining exact v2 compatibility", () => {
  const aggregate = (version, count) => Array.from({length: count}, (_, i) => i === 33 ? version : 0);
  const valid = values => validState({sequence: 1, kind: "A", payload: values.join(",")});
  assert.equal(valid(aggregate(2, 38)), true);
  for (const coins of [0, 1, 5, 64]) {
    const values = aggregate(3, 39); values[38] = coins;
    assert.equal(valid(values), true);
  }
  for (const coins of [-1, 65, 0.5, 1e20]) {
    const values = aggregate(3, 39); values[38] = coins;
    assert.equal(valid(values), false);
  }
  for (const [version, length] of [[2,39], [3,38], [3,40], [4,39]])
    assert.equal(valid(aggregate(version,length)), false);
});

test("held coins replace rather than accumulate, clear at zero, and preserve replay state", async () => {
  const socket = (self, group) => ({
    attachment: {self, group, latest: {}, lastSequence: 0, lease: {expiresAt: Date.now()+600000}}, sent: [],
    deserializeAttachment() {return this.attachment;},
    serializeAttachment(value) {this.attachment = value;},
    send(value) {this.sent.push(JSON.parse(value));}, close() {assert.fail("unexpected close");}
  });
  const a=socket("a","party"), b=socket("b","party"), outsider=socket("c","other");
  const room=new SyncRoom({getWebSockets:()=>[a,b,outsider]});
  const send=async (sequence,coins) => {
    const values=Array.from({length:39},(_,i)=>i===33?3:0); values[38]=coins;
    await room.webSocketMessage(a,JSON.stringify({sequence,kind:"A",payload:values.join(",")}));
  };
  await send(1,3); await send(2,3);
  assert.equal(b.sent.length,1); assert.equal(outsider.sent.length,0);
  await send(3,1); await send(4,0);
  assert.equal(b.sent.at(-1).payload.split(",")[38],"0");
  assert.equal(a.attachment.latest.A.payload.split(",")[38],"0");
  await send(3,5);
  assert.equal(a.attachment.latest.A.payload.split(",")[38],"0");
  assert.equal(b.sent.length,3);
});


test("tab list mini and scoreboard m IDs map to the same lobby",()=>{
 assert.equal(canonicalLobbyId("mini147AH"),canonicalLobbyId("m147AH"));
 assert.equal(canonicalLobbyId("MINI147ah"),"m147ah");
 assert.notEqual(canonicalLobbyId("mini148AH"),canonicalLobbyId("m147AH"));
 assert.equal(canonicalLobbyId("mega12A"),"mega12a");
});
test("combined Sparkling replay preserves catches after their reporter leaves",async()=>{
 const socket=(self,group)=>({attachment:{self,group,latest:{},lastSequence:0,lease:{expiresAt:Date.now()+600000}},sent:[],
 deserializeAttachment(){return this.attachment},serializeAttachment(v){this.attachment=v},
 send(v){this.sent.push(JSON.parse(v))},close(){}});
 const a=socket("a","party"),b=socket("b","party"),outside=socket("c","other");
 const room=new SyncRoom({getWebSockets:()=>[a,b,outside]});
 await room.webSocketMessage(a,JSON.stringify({sequence:1,kind:"S",payload:"1,0,0,0"}));
 assert.equal(b.sent.find(v=>v.type==="sparklings").payload,"1,0,0,0");
 await room.webSocketMessage(b,JSON.stringify({sequence:1,kind:"S",payload:"0,0,1,0"}));
 assert.equal(room.sparklingSnapshot("party"),"1,0,1,0");
 b.attachment.closed=true;
 assert.equal(room.sparklingSnapshot("party"),"1,0,1,0");
 assert.equal(outside.sent.length,0);
 await room.webSocketMessage(a,JSON.stringify({sequence:2,kind:"S",payload:"3,0,0,0"}));
 assert.equal(room.sparklingSnapshot("party"),"3,0,1,0");
 assert.equal(room.sparklingSnapshot("other"),"0,0,0,0");
});

 test('coordination failure closes partial connections and cooldown survives hibernation',async()=>{
  const data=new Map();let calls=0,writes=0;
  let saved={lease:{expiresAt:Date.now()+600000}};
  const peer={sent:[],closed:false,deserializeAttachment:()=>saved,serializeAttachment:v=>{saved=v;},close(){this.closed=true;},send(v){this.sent.push(JSON.parse(v));}};
  const state={getWebSockets:()=>[peer],storage:{get:async k=>data.get(k),put:async(k,v)=>{writes++;data.set(k,v);}}};
  const env={PARTY_COORDINATION:{idFromName:x=>x,get:()=>({fetch:async()=>{calls++;return new Response(null,{status:429,headers:{'retry-after':'60'}});}})}};
  const attachment={rawRoster:['a'.repeat(32)],rawSelf:'a'.repeat(32),roomKey:'r'.repeat(32),connectionId:'test',lease:{expiresAt:Date.now()+600000}};
  let room=new SyncRoom(state,env);
  await room.coordinate(attachment,{action:'hello',present:[],locked:{}});
  assert.equal(peer.sent[0].type,'hotspots-unavailable');assert.equal(peer.closed,true);
  assert.equal(calls,1);assert.equal(writes,1);
  await room.coordinate(attachment,{action:'close'});
  room=new SyncRoom(state,env);
  await room.coordinate(attachment,{action:'hello',present:[],locked:{}});
  assert.equal(calls,1);assert.equal(writes,1);
 });

test('unchanged coordination heartbeats coalesce across room hibernation; real changes and reconnects remain immediate',async()=>{
 let attachment={rawRoster:['a'.repeat(32)],rawSelf:'a'.repeat(32),roomKey:'r'.repeat(32),connectionId:'test',lease:{expiresAt:Date.now()+600000}};
 let calls=0;
 const peer={deserializeAttachment:()=>structuredClone(attachment),serializeAttachment:v=>{attachment=structuredClone(v);},send:()=>{}};
 const state={getWebSockets:()=>[peer],storage:{get:async()=>undefined}};
 const env={PARTY_COORDINATION:{idFromName:x=>x,get:()=>({fetch:async()=>{calls++;return Response.json({version:1,assignments:{}});}})}};
 const hello={action:'hello',version:1,present:attachment.rawRoster,locked:{},display:true,leader:true,ticketed:false};
 for(let i=0;i<40;i++)await new SyncRoom(state,env).coordinate(attachment,hello);
 assert.equal(calls,1);
 await new SyncRoom(state,env).coordinate(attachment,{...hello,ticketed:true});assert.equal(calls,2);
 attachment.coordinationHello.at-=240001;
 await new SyncRoom(state,env).coordinate(attachment,{...hello,ticketed:true});assert.equal(calls,2);
 delete attachment.coordinationHello;attachment.connectionId='reconnected';
 await new SyncRoom(state,env).coordinate(attachment,{...hello,ticketed:true});assert.equal(calls,3);
});

test("overlapping welcomes share one roster read and only expose the sender's order",async()=>{
  const room=new SyncRoom({getWebSockets:()=>[]});
  const forest=["FOREST","HAUNTED","ICY","CAVERN"], icy=["ICY","FOREST","HAUNTED","CAVERN"];
  let release,calls=0;
  room.requestPreference=async()=>{calls++; return new Promise(resolve=>{release=resolve;});};
  const a={rawRoster:["a","b"],rawSelf:"a"}, b={rawRoster:["b","a"],rawSelf:"b"};
  const first=room.preference(a),second=room.preference(b);
  assert.equal(calls,1);release({orders:{a:forest,b:icy}});
  assert.deepEqual(await first,forest);assert.deepEqual(await second,icy);
  const later=room.preference(a);assert.equal(calls,2);
  release({orders:{a:icy}});assert.deepEqual(await later,icy);
});
