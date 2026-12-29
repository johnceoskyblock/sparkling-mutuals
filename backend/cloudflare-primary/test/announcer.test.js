import test from 'node:test';
import assert from 'node:assert/strict';
import {newRun,updateRun,advance,snapshot,validHotspotMessage} from '../src/hotspot-state.js';
const ids=['1','2','3'].map(x=>x.repeat(32));
function hello(r,i,options={}) {updateRun(r,ids[i],{version:1,action:'hello',display:false,ticketed:true,leader:false,present:[],locked:{},canAnnounce:true,...options},{id:String(i),expires:100000},0);}
function ready(r){for(const [i,id] of ids.entries())if(r.connections[id])updateRun(r,id,{action:'report',player:id,biome:['ICY','FOREST','CAVERN'][i]},{},0);advance(r,{},30000);advance(r,{},32000);}
test('elects leader at notice grace, preserves actual leader and freezes across departure',()=>{
 const r=newRun('run','room',ids,0);hello(r,1);hello(r,0,{leader:true});
 assert.equal(snapshot(r,{},0).announcer,null);ready(r);
 assert.equal(snapshot(r,{},32000).announcer,ids[0]);
 updateRun(r,ids[0],{action:'leave'},{id:'0'},33000);advance(r,{},34000);
 assert.equal(snapshot(r,{},34000).announcer,ids[0]);assert.deepEqual(snapshot(r,{},34000).notifications,[]);
});
test('sticky candidate wins over leader; only elected sender may ack Announce All IDs',()=>{
 const r=newRun('run','room',ids,0);r.previousAnnouncer=ids[1];hello(r,0,{leader:true});hello(r,1);ready(r);
 assert.equal(snapshot(r,{},32000).announcer,ids[1]);assert.equal(r.leader,ids[0]);
 updateRun(r,ids[0],{action:'ack',id:'run:'+ids[0]},{},33000);assert.equal(r.acknowledged[ids[0]],undefined);
 updateRun(r,ids[1],{action:'ack',id:'run:'+ids[0]},{},33000);assert.equal(r.acknowledged[ids[0]],true);
 assert.equal(snapshot(structuredClone(r),{},33000).announcer,ids[1]);
});
test('legacy leader reserves authority; opt-out does not; invalid flags rejected',()=>{
 const r=newRun('run','room',ids,0);hello(r,1);hello(r,0,{leader:true,canAnnounce:undefined});ready(r);assert.equal(snapshot(r,{},32000).announcer,ids[0]);
 const s=newRun('run','room',ids,0);hello(s,1);hello(s,0,{leader:true,canAnnounce:false});ready(s);assert.equal(snapshot(s,{},32000).announcer,ids[1]);
 assert.equal(validHotspotMessage({version:1,action:'hello',display:true,leader:false,present:[],locked:{},canAnnounce:'yes'},ids),false);
});
test('null election remains frozen when eligible client arrives later',()=>{
 const r=newRun('run','room',ids,0);hello(r,0,{canAnnounce:false});ready(r);hello(r,1);advance(r,{},35000);assert.equal(snapshot(r,{},35000).announcer,null);
});
test('opt-out suspends authority without electing replacement or changing locks',()=>{
 const r=newRun('run','room',ids,0);hello(r,0);hello(r,1);ready(r);const locks={...r.assignments};
 hello(r,0,{canAnnounce:false});advance(r,{},33000);
 assert.equal(snapshot(r,{},33000).announcer,ids[0]);assert.deepEqual(snapshot(r,{},33000).notifications,[]);
 updateRun(r,ids[0],{action:'ack',id:'run:'+ids[1]},{},33000);assert.equal(r.acknowledged[ids[1]],undefined);assert.deepEqual(r.assignments,locks);
});
