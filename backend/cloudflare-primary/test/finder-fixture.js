import worker from '../src/index.js';
import {PartyFinder} from '../src/finder.js';
export {AuthNonce,SyncRoom,PartyCoordination,SyncAdmission} from '../src/index.js';
// Test-only proof substitution. Production exports/bindings never reference this class.
export class FinderTest extends PartyFinder {
 async fetch(req) {if(new URL(req.url).pathname.endsWith('/__test_sockets')) return Response.json(this.ctx.getWebSockets().map(ws=>({self:ws.deserializeAttachment()?.self,state:ws.readyState})));return super.fetch(req)}
 async verifiedProfile(username) {
  const match=/^User([0-9]+)$/.exec(username);
  return match ? {id:(Number(match[1])+1).toString(16).padStart(32,'0'),name:username} : {id:'f'.repeat(32),name:'Different'};
 }
}
export default {fetch(request,env){return worker.fetch(request,{...env,
 AUTH_TOKEN_SECRET:'runtime-only-token',IDENTITY_HMAC_SECRET:'runtime-only-id',ROOM_HMAC_SECRET:'runtime-only-room',
 INGRESS_RATE_LIMIT:{limit:async()=>({success:true})},SERVICE_RATE_LIMIT:{limit:async()=>({success:true})},CLIENT_RATE_LIMIT:{limit:async()=>({success:true})},AUTH_RATE_LIMIT:{limit:async()=>({success:true})},AUTH_ACCOUNT_RATE_LIMIT:{limit:async()=>({success:true})}})}};
