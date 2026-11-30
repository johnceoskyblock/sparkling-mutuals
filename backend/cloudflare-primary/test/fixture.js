import productionWorker from "../src/index.js";
export {AuthNonce, SyncRoom, PartyCoordination, SyncAdmission} from "../src/index.js";
export default { async fetch(request, env) {
  const url = new URL(request.url);
  if(url.pathname.startsWith('/v1/'))return productionWorker.fetch(request,{...env,
    IDENTITY_HMAC_SECRET:'runtime-only-id',AUTH_TOKEN_SECRET:'runtime-only-token',ROOM_HMAC_SECRET:'runtime-only-room',
    INGRESS_RATE_LIMIT:{limit:async()=>({success:true})},SERVICE_RATE_LIMIT:{limit:async()=>({success:true})},
    CLIENT_RATE_LIMIT:{limit:async()=>({success:true})},AUTH_RATE_LIMIT:{limit:async()=>({success:true})},AUTH_ACCOUNT_RATE_LIMIT:{limit:async()=>({success:true})}});
return new Response(null,{status:404});}};