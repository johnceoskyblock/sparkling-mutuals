import test from "node:test";
import assert from "node:assert/strict";
import {newRun,updateRun,advance,snapshot,nextDeadline,validHotspotMessage} from "../src/hotspot-state.js";
const ids = ["1","2","3","4"].map(v=>v.repeat(32));
function setup(size=4) { return newRun("test", "room", ids.slice(0,size),0); }
function hello(run,n,now=0,options={}) { updateRun(run,ids[n],{version:1,action:"hello",display:true,ticketed:true,leader:n===0,present:[],locked:{},...options},{id:String(n),expires:999999},now); }
function report(run,n,biome,now=0) { updateRun(run,ids[n],{action:"report",player:ids[n],biome},{},now); }
test("all-ready allocation is immediate, partial reports retain the thirty-second deadline",()=>{
 const r=setup(), wins={};ids.forEach((_,i)=>hello(r,i));
 report(r,0,"FOREST",0);report(r,1,"FOREST",1000);report(r,2,"ICY",2200);
 advance(r,wins,29999);assert.deepEqual(r.assignments,{});
 report(r,0,"FOREST",29999);assert.equal(nextDeadline(r,29999),30000);
 advance(r,wins,30000);assert.equal(Object.keys(r.assignments).length,4);
 const pair=setup(2);hello(pair,0);hello(pair,1);report(pair,0,"FOREST",0);report(pair,1,"ICY",1000);
 advance(pair,{},1000);assert.equal(pair.initialDone,true);
});
test("late arrivals cannot displace finalized choices and use 250ms batch",()=>{
 const r=setup(),wins={};hello(r,0);report(r,0,"FOREST");advance(r,wins,30000);
 hello(r,1,30100);report(r,1,"FOREST",30100);advance(r,wins,30349);assert.equal(r.assignments[ids[1]],undefined);
 advance(r,wins,30350);assert.equal(r.assignments[ids[0]],"FOREST");assert.equal(r.assignments[ids[1]],"CAVERN");
 assert.equal(wins[ids[0]],1);assert.equal(wins[ids[1]],undefined);
});
test("fairness gives contested hotspot to fewer wins and only confirmed attendees participate",()=>{
 const r=setup(),wins={[ids[0]]:8,[ids[1]]:2};hello(r,0);hello(r,1);
 report(r,0,"ICY");report(r,1,"ICY");report(r,2,"HAUNTED");advance(r,wins,30000);
 assert.equal(r.assignments[ids[1]],"ICY");assert.equal(r.assignments[ids[2]],undefined);assert.equal(wins[ids[1]],3);
});
test("leader-only instructions, display suppression, stable IDs and acknowledgment",()=>{
 const r=setup(2);hello(r,0);hello(r,1,0,{display:false});report(r,0,"FOREST");report(r,1,"ICY");advance(r,{},2000);
 assert.equal(snapshot(r,{},3999).notifications.length,0);advance(r,{},4000);
 const n=snapshot(r,{},4000).notifications;assert.equal(n.length,1);assert.equal(n[0].player,ids[1]);
 updateRun(r,ids[1],{action:"ack",id:n[0].id},{},4000);assert.equal(snapshot(r,{},4000).notifications.length,1);
 updateRun(r,ids[0],{action:"close"},{id:"0"},4000);assert.equal(snapshot(r,{},4000).notifications.length,0);
 hello(r,0,4100);assert.equal(snapshot(r,{},4100).notifications[0].id,n[0].id);
 updateRun(r,ids[0],{action:"ack",id:n[0].id},{},4100);assert.equal(snapshot(r,{},4100).notifications.length,0);
 assert.equal(nextDeadline(r,4100),null);
});
test("fallback imports stay fixed; conflicts freeze without moving anyone",()=>{
 const r=setup();hello(r,0,0,{locked:{[ids[0]]:"HAUNTED"}});report(r,0,"FOREST");advance(r,{},30000);
 assert.equal(r.assignments[ids[0]],"HAUNTED");
 hello(r,1,5100,{locked:{[ids[1]]:"HAUNTED"}});advance(r,{},6000);
 assert.equal(r.conflict,true);assert.equal(r.assignments[ids[1]],undefined);assert.equal(nextDeadline(r,6000),null);
});
test("wire validates bounded UUID roster and known biome values",()=>{
 const good={version:1,action:"hello",display:true,leader:false,present:[],locked:{}};
 assert.equal(!!validHotspotMessage(good,ids),true);
 assert.equal(!!validHotspotMessage({...good,present:["unknown"]},ids),false);
 assert.equal(!!validHotspotMessage({...good,locked:{[ids[0]]:"bogus"}},ids),false);
 assert.equal(!!validHotspotMessage({version:1,action:"report",player:ids[0],biome:"FOREST"},ids),true);
});

test("explicit visit departure retires a run; transport disconnect alone never does",()=>{
 const r=setup(2);hello(r,0);hello(r,1);report(r,0,"ICY");report(r,1,"FOREST");advance(r,{},2000);
 updateRun(r,ids[0],{action:"close"},{id:"0"},2100);assert.equal(r.ended,false);
 hello(r,0,2200);updateRun(r,ids[0],{action:"leave"},{id:"0"},2300);assert.equal(r.ended,false);
 updateRun(r,ids[1],{action:"leave"},{id:"1"},2400);assert.equal(r.ended,true);
 assert.equal(nextDeadline(r,2400),null);assert.equal(snapshot(r,{},5000).notifications.length,0);
});


test("lease renewal does not reannounce an already displayed assignment",()=>{
 const r=setup(2),wins={};hello(r,0);hello(r,1);report(r,0,"FOREST");report(r,1,"ICY");advance(r,wins,2000);
 const assignments={...r.assignments},fairness={...wins};
 updateRun(r,ids[1],{action:"close"},{id:"1"},600000);advance(r,wins,600000);
 assert.deepEqual(snapshot(r,wins,600001).notifications,[]);
 hello(r,1,602000);advance(r,wins,602000);
 assert.deepEqual(snapshot(r,wins,602000).notifications,[]);
 assert.deepEqual(r.assignments,assignments);assert.deepEqual(wins,fairness);
});
test("ticketless clients sync presence without allocation until ticket activation",()=>{
 const r=setup(2);hello(r,0);hello(r,1,0,{ticketed:false});report(r,0,"FOREST");
 hello(r,0,100,{present:[ids[1]]});advance(r,{},30000);
 assert.equal(r.assignments[ids[1]],undefined);
 assert.equal(snapshot(r,{},8000).notifications.some(n=>n.player===ids[1]),false);
 hello(r,1,8100,{ticketed:true});report(r,1,"ICY",8100);advance(r,{},8350);
 assert.equal(r.assignments[ids[1]],"ICY");
});
test("leaving members cannot be resurrected by stale peer presence or receive instructions",()=>{
 const r=setup(2);hello(r,0);hello(r,1,0,{display:false});report(r,0,"FOREST");report(r,1,"ICY");advance(r,{},2000);
 updateRun(r,ids[1],{action:"leave"},{id:"1"},2500);
 hello(r,0,2600,{present:[ids[1]]});advance(r,{},30000);
 assert.equal(r.present[ids[1]],undefined);assert.deepEqual(snapshot(r,{},5000).notifications,[]);
});

test("late arrival gets its own display grace and cannot reshuffle earlier assignments",()=>{
 const r=setup(), wins={};hello(r,0);report(r,0,"FOREST");advance(r,wins,30000);
 const first=r.assignments[ids[0]];
 assert.equal(r.assignments[ids[1]],undefined);
 hello(r,0,40000,{present:[ids[1]]});report(r,1,"FOREST",40000);advance(r,wins,40250);
 assert.ok(r.assignments[ids[1]]);assert.equal(r.assignments[ids[0]],first);
 assert.equal(snapshot(r,wins,42249).notifications.some(n=>n.player===ids[1]),false);
 assert.equal(nextDeadline(r,40250),42250);
 advance(r,wins,42250);
 assert.equal(snapshot(r,wins,42250).notifications.filter(n=>n.player===ids[1]).length,1);
});
test("delayed display connection suppresses chat and remains known across reconnect",()=>{
 const r=setup(), wins={};hello(r,0);report(r,0,"FOREST");advance(r,wins,30000);
 hello(r,0,40000,{present:[ids[1]]});report(r,1,"FOREST",40000);advance(r,wins,40250);
 hello(r,1,41500);advance(r,wins,41500);
 assert.equal(snapshot(r,wins,26000).notifications.some(n=>n.player===ids[1]),false);
 updateRun(r,ids[1],{action:"close"},{id:"1"},21500);advance(r,wins,41500);
 assert.equal(snapshot(r,wins,28000).notifications.some(n=>n.player===ids[1]),false);
});

test("contested Forest compares confirmed grants, preference, then descending UUID", () => {
  const first = ["FOREST","ICY","HAUNTED","CAVERN"];
  function winner(left,right,wins={}) {
    const run=setup(2);
    hello(run,0,0,left); hello(run,1,0,right);
    report(run,0,"FOREST"); report(run,1,"FOREST");
    advance(run,wins,1000);
    return ids.find(id=>run.assignments[id]==="FOREST");
  }
  assert.equal(winner({startingItems:{birdFood:2}},{startingItems:{birdFood:0}}),ids[0]);
  assert.equal(winner({startingItems:{birdFood:2}},{}),ids[1]);
  assert.equal(winner({hotspotPreference:first},{}),ids[0]);
  assert.equal(winner({},{display:false}),ids[0]);
  assert.equal(winner({},{display:false},{[ids[0]]:1}),ids[1]);
});
