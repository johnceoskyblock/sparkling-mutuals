import {it,expect} from 'vitest';
import {Allocation} from '../src/allocator';
const ids=['1','2','3'].map(x=>x.repeat(32));
function hello(a:Allocation,i:number,extra:Record<string,unknown>={}){a.hello(ids[i],{display:false,ticketed:true,leader:false,present:[],locked:{},canAnnounce:true,...extra},0);}
function ready(a:Allocation){a.report(ids[0],'ICY',0);a.report(ids[1],'FOREST',0);a.allocate(30000);a.allocate(32000);}
it('elects once at grace and does not replace on disconnect or late leader',()=>{
 const a=new Allocation(ids);hello(a,1);hello(a,0,{leader:true});expect(a.snapshot(0,ids[0]).announcer).toBe(null);ready(a);
 expect(a.snapshot(32000,ids[0]).announcer).toBe(ids[0]);a.disconnect(ids[0]);a.allocate(33000);
 expect(a.snapshot(33000,ids[1]).announcer).toBe(ids[0]);expect(a.snapshot(33000,ids[1]).notifications).toEqual([]);
});
it('retains prior eligible sender before leader and restricts all assignment acks',()=>{
 const a=new Allocation(ids);a.previousAnnouncer=ids[1];hello(a,0,{leader:true});hello(a,1);ready(a);
 expect(a.snapshot(32000,ids[1]).announcer).toBe(ids[1]);expect(a.leader).toBe(ids[0]);
 expect(a.snapshot(32000,ids[0]).notifications).toEqual([]);
 expect(()=>a.ack(ids[0],a.run+':'+ids[0])).toThrow();a.ack(ids[1],a.run+':'+ids[0]);
 expect(Allocation.restore(a.toJSON()).snapshot(33000,ids[1]).announcer).toBe(ids[1]);
});
it('reserves a legacy leader and validates opt-outs',()=>{
 const a=new Allocation(ids);hello(a,1);hello(a,0,{leader:true,canAnnounce:undefined});ready(a);expect(a.snapshot(32000,ids[0]).announcer).toBe(ids[0]);
 const b=new Allocation(ids);hello(b,1);hello(b,0,{leader:true,canAnnounce:false});ready(b);expect(b.snapshot(32000,ids[1]).announcer).toBe(ids[1]);
 expect(()=>hello(b,2,{canAnnounce:'yes'})).toThrow();
});
it('late legacy leader cannot take frozen fallback; opt-out suspends delivery and ack',()=>{
 const a=new Allocation(ids);hello(a,0);ready(a);expect(a.snapshot(32000,ids[0]).announcer).toBe(ids[0]);
 hello(a,1,{leader:true,canAnnounce:undefined});a.allocate(33000);expect(a.snapshot(33000,ids[1]).notifications).toEqual([]);
 hello(a,0,{canAnnounce:false});a.allocate(34000);expect(a.snapshot(34000,ids[0]).announcer).toBe(ids[0]);expect(a.snapshot(34000,ids[0]).notifications).toEqual([]);
 expect(()=>a.ack(ids[0],a.run+':'+ids[0])).toThrow();
});
