import test from 'node:test';
import assert from 'node:assert/strict';
import {FinderStore,parseDraft,FinderError} from '../src/finder-model.js';
const [a,b,c,d,e]=['a','b','c','d','e'].map(x=>x.repeat(32));
const draft=()=>parseDraft({mode:'unique',hotspot:true,members:[a]});
test('finder reserves at most four seats and expires reservations',()=>{const s=new FinderStore();s.publish(a,'Host',draft(),0);const r=s.join(b,'Guest',a,1);s.join(c,'Other',a,2);s.join(d,'Third',a,3);assert.throws(()=>s.join(e,'Extra',a,4));s.invited(a,r.id,4);assert.equal(s.requests(a,5)[0].status,'invited');assert.equal(s.join(e,'Extra',a,60005).status,'pending')});
test('finder retry, acknowledgement and cancellation retain ownership',()=>{const s=new FinderStore();s.publish(a,'Host',draft(),0);const r=s.join(b,'Guest',a,1);assert.equal(s.join(b,'Guest',a,2).id,r.id);assert.throws(()=>s.invited(c,r.id,3),FinderError);s.remove(c);s.cancel(c,r.id);assert.equal(s.requests(a,5).length,1);s.cancel(b,r.id);assert.equal(s.requests(a,6).length,0)});
test('membership consumes reservations and edits invalidate advertised options',()=>{const s=new FinderStore();s.publish(a,'Host',draft(),0);s.join(b,'Guest',a,1);s.publish(a,'Host',{...draft(),members:[a,b]},2);assert.equal(s.requests(a,3).length,0);s.join(c,'Other',a,4);s.publish(a,'Host',{...draft(),mode:'warp_doom'},5);assert.equal(s.requests(a,6).length,0);assert.equal(s.list(120006).length,0)});
test('finder permits only approved modes and safe identities',()=>{assert.throws(()=>parseDraft({mode:'p kick',hotspot:true,members:[a]}));assert.throws(()=>parseDraft({...draft(),members:[a,a]}));assert.throws(()=>new FinderStore().publish(a,'Host\np kick',draft(),0));for(const mode of ['unique','full_clear','sparkling','warp_doom','warp_wumpa'])assert.equal(parseDraft({...draft(),mode}).mode,mode)});
test('guest cannot reserve different hosts and each request retains listing revision',()=>{const s=new FinderStore();s.publish(a,'Host',draft(),0);s.publish(c,'Other',{...draft(),members:[c]},0);const r=s.join(b,'Guest',a,1);assert.equal(r.mode,'unique');assert.equal(r.hotspot,true);assert.equal(r.hostName,'Host');assert.throws(()=>s.join(b,'Guest',c,2));s.remove(a);assert.equal(s.requests(b,3).length,0)});
test('external roster growth preserves oldest valid seats',()=>{const s=new FinderStore();s.publish(a,'Host',draft(),0);const first=s.join(b,'Guest',a,1);const second=s.join(c,'Other',a,2);s.join(d,'Third',a,3);s.publish(a,'Host',{...draft(),members:[a,e]},4);assert.deepEqual(s.requests(a,5).map(x=>x.id),[first.id,second.id])});

test('optional Finder requirements round-trip and remain advisory',()=>{
 const s=new FinderStore(),requirements={minimumSafariLevel:50,requiredGear:['majestic_belt','masterful_capture_balls','eagle_pet']};
 const row=s.publish(a,'Host',parseDraft({...draft(),...requirements}),0);
 assert.equal(row.minimumSafariLevel,50);
 assert.deepEqual(row.requiredGear,['masterful_capture_balls','eagle_pet','majestic_belt']);
 assert.equal(s.join(b,'Guest',a,1).host,a,'no stat or gear proof is required to join');
 assert.deepEqual(new FinderStore(s.snapshot()).list(2)[0],row,'requirements survive storage restoration');
});

test('refresh keeps requirement revision but editing or clearing invalidates reservations',()=>{
 const s=new FinderStore(),d={...draft(),minimumSafariLevel:25,requiredGear:['majestic_belt','eagle_pet']};
 const initial=s.publish(a,'Host',d,0),request=s.join(b,'Guest',a,1);
 const refresh=s.publish(a,'Host',{...d,requiredGear:['eagle_pet','majestic_belt']},2);
 assert.equal(refresh.revision,initial.revision);
 assert.equal(s.requests(b,3)[0].id,request.id);
 const levelEdit=s.publish(a,'Host',{...d,minimumSafariLevel:26},4);
 assert.notEqual(levelEdit.revision,refresh.revision);assert.equal(s.requests(b,5).length,0);
 s.join(b,'Guest',a,6);
 const gearEdit=s.publish(a,'Host',{...d,minimumSafariLevel:26,requiredGear:['eagle_pet']},7);
 assert.notEqual(gearEdit.revision,levelEdit.revision);assert.equal(s.requests(b,8).length,0);
 s.join(b,'Guest',a,9);
 const clear=s.publish(a,'Host',draft(),10);
 assert.notEqual(clear.revision,gearEdit.revision);assert.equal(clear.minimumSafariLevel,undefined);
 assert.deepEqual(clear.requiredGear,[]);assert.equal(s.requests(b,11).length,0);
});

test('legacy stored listing and old publish keep the same unrestricted revision',()=>{
 const old={mode:'unique',hotspot:true,members:[a],id:a,name:'Host',updated:0,revision:'legacy'};
 const s=new FinderStore({listings:[old],joins:[]});s.join(b,'Guest',a,1);
 assert.equal(s.publish(a,'Host',{mode:'unique',hotspot:true,members:[a]},2).revision,'legacy');
 assert.equal(s.requests(b,3).length,1);
});

test('invalid levels and gear are rejected without accepting extra constraint types',()=>{
 for(const minimumSafariLevel of [null,0,-1,1.5,'25',Infinity,NaN,2147483648])
  assert.throws(()=>parseDraft({...draft(),minimumSafariLevel}),FinderError);
 for(const minimumSafariLevel of [1,2147483647])assert.equal(parseDraft({...draft(),minimumSafariLevel}).minimumSafariLevel,minimumSafariLevel);
 for(const requiredGear of [null,'eagle_pet',{},['unknown'],['Eagle Pet'],['eagle_pet','eagle_pet'],['masterful_capture_balls','eagle_pet','majestic_belt','unknown']])
  assert.throws(()=>parseDraft({...draft(),requiredGear}),FinderError);
});
