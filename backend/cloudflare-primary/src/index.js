import {
  RequestError,
  SCHEMA_VERSION,
  errorResponse,
  jsonResponse,
  normalizeUuid,
  readJsonBounded
} from "./contract.js";
import { transportVersion, minimumTransport } from "./sync-transport.js";
import { AuthNonce, createUuidSession } from "./auth.js";
import { ingressLimit } from './service-limits.js';
import { constantTime, hmac, verifyToken } from "./crypto.js";
import { PartyCoordination } from "./party-coordination.js";
import { SyncRoom, canonicalLobbyId } from "./sync-room.js";
import { diagnostic, failureReason, routeName } from "./diagnostics.js";
import { PartyFinder } from "./finder.js";

export { AuthNonce, SyncRoom, PartyCoordination, PartyFinder };

export {SyncAdmission} from "./sync-admission.js";

const JSON_TYPE = "application/json";
const LOBBY = /^[A-Za-z0-9_-]{1,64}$/;

export default {
  async fetch(request, env) {
    const started = Date.now(), requestId = crypto.randomUUID();
    const trace = {stage:'ingress', requestId, route:routeName(new URL(request.url).pathname)};
    let response, reason = 'ok';
    try { response = await dispatch(request, env, trace); }
    catch (error) { reason = failureReason(error); response = errorResponse(error); }
    if(response.status>=500)reason=response.headers.get('x-safari-error-reason') || reason;
    if (response.status === 429) reason = response.headers.get('x-safari-limit-reason') || reason;
    diagnostic('request', {...trace, status:response.status, elapsedMs:Math.max(0,Date.now()-started),
      reason:reason === 'ok' && response.status >= 400 ? 'rejected' : reason});
    // Preserve WebSocket upgrades exactly; ordinary responses get an opaque support ID.
    if (response.status === 101) return response;
    const headers = new Headers(response.headers);
    headers.set('x-safari-request-id',requestId);
    return new Response(response.body,{status:response.status,statusText:response.statusText,headers});
  }
};

async function dispatch(request, env, trace) {
      const url = new URL(request.url);
      // Reject obsolete transports before authentication, admission or DO access.
      if(url.pathname==='/v1/sync') {
        const version=transportVersion(request.headers), minimum=minimumTransport(env);
        if(!version || version<minimum)return jsonResponse({error:'sync_update_required',minimumProtocol:minimum,
          message:'Update your mod to use party sync'},426,{'x-safari-sync-update-required':'true'});
      }
      await ingressLimit(request, env);
      // Finder has its own verified identity and storage, independent of Safari run sync.
      if (url.pathname.startsWith('/v1/party-finder/')) {
        trace.stage = 'party-finder';
        if (env.FINDER_ENABLED !== 'true') return jsonResponse({error:'finder_not_deployed'},503);
        return env.FINDER.get(env.FINDER.idFromName('finder-v1')).fetch(request);
      }
      if (request.method === "GET" && url.pathname === "/v1/health") {
        return jsonResponse({
          schema: SCHEMA_VERSION,
          status: "ok",
          authentication: {status:'ok',method:'uuid-claim',identityVerified:false}
        });
      }
      if (request.method === 'POST' && url.pathname === '/v1/auth/uuid/session') {
        requireJson(request);
        return jsonResponse(await createUuidSession(request, env, trace));
      }
      if(request.method !== 'GET' || url.pathname !== '/v1/sync') throw new RequestError(404,'not_found','Unknown sync route');
      trace.stage = 'token';
      const session = await verifyToken(env, request.headers.get("authorization"));
      if (session === null) throw new RequestError(401, "unauthorized", "Minecraft authentication is required");
      trace.stage = 'client-limit';
      const rate = await env.CLIENT_RATE_LIMIT.limit({ key: session.sub });
      if (!rate.success) throw new RequestError(429, "rate_limited", "Too many SafariUtils requests");

      return synchronize(request, env, session.sub);
}

async function synchronize(request, env, subject) {
  if (request.headers.get("upgrade")?.toLowerCase() !== "websocket") {
    throw new RequestError(426, "upgrade_required", "A WebSocket upgrade is required");
  }
  const lobby = request.headers.get("x-safariutils-lobby") ?? "";
  if (!LOBBY.test(lobby)) throw new RequestError(400, "invalid_lobby", "Safari lobby is invalid");
  const rawRoster = (request.headers.get("x-safariutils-roster") ?? "").split(",");
  const roster = rawRoster.map(normalizeUuid);
  if (roster.length < 1 || roster.length > 4 || roster.some(value => value === null)) {
    throw new RequestError(400, "invalid_roster", "Party roster is invalid");
  }
  const unique = [...new Set(roster)];
  if (unique.length !== roster.length) throw new RequestError(400, "invalid_roster", "Party roster is invalid");
  const localUuid = normalizeUuid(request.headers.get("x-safariutils-player"));
  if (localUuid === null || !unique.includes(localUuid)) {
    throw new RequestError(400, "invalid_roster", "Local player is missing from party roster");
  }
	const expectedSubject = await hmac(env.IDENTITY_HMAC_SECRET, localUuid);
	if (!constantTime(expectedSubject, subject)) {
		throw new RequestError(403, "identity_mismatch", "Session player does not match local player");
	}

  const lobbyKey = await hmac(env.ROOM_HMAC_SECRET, `lobby:${canonicalLobbyId(lobby)}`);
  const tags = await Promise.all(unique.map(uuid =>
    hmac(env.ROOM_HMAC_SECRET, `member:${lobbyKey}:${uuid}`)));
  const self = tags[unique.indexOf(localUuid)];
  const guard = env.SYNC_ADMISSION.get(env.SYNC_ADMISSION.idFromName("global"));
  const admission = await guard.fetch("https://cache.internal/sync-admit", {
    method: "POST", body: JSON.stringify({ subject })
  });
  if (!admission.ok) return admission;
  const lease = await admission.json();
  const metadata = { self, roster: tags, subject, lease, rawSelf: localUuid, rawRoster: unique, roomKey: lobbyKey };
  const room = env.SYNC_ROOM.get(env.SYNC_ROOM.idFromName(lobbyKey));
  const headers = new Headers({ upgrade: "websocket", "x-sync-metadata": JSON.stringify(metadata) });
  if(transportVersion(request.headers)>=2)headers.set("x-safariutils-sync-protocol", String(transportVersion(request.headers)));
  let response;
  try {
    response = await room.fetch(new Request("https://sync.internal/connect", { method: "GET", headers }));
    return response;
  } finally {
    if (response?.status !== 101) {
      await guard.fetch("https://cache.internal/sync-release", {
        method: "POST", body: JSON.stringify({ subject, id: lease.id })
      }).catch(() => {}); // An unreleased reservation expires; never grant an unreserved socket.
    }
  }
}

function requireJson(request) {
  const contentType = request.headers.get("content-type") ?? "";
  if (!contentType.toLowerCase().startsWith(JSON_TYPE)) {
    throw new RequestError(415, "invalid_content_type", "Expected application/json");
  }
}

