import { budgetState } from './usage-budget.js';
import { RequestError, errorResponse, normalizeUuid, readJsonBounded } from "./contract.js";
import { diagnostic } from "./diagnostics.js";
import { upstreamFailure } from './upstream-diagnostics.js';
import {SERVICE_BUDGETS, admissionError} from './service-limits.js';
import { ReservedAdmission } from "./reserved-admission.js";
import {
  authProofPayload,
  certificatePayload,
  constantTime,
  derFromServiceKey,
  fromBase64,
  hmac,
  issueToken,
  validRsaSubjectPublicKeyInfo,
  verifyMinecraftCertificate,
  verifyRsaSha256
} from "./crypto.js";

const MOJANG_KEYS = "https://api.minecraftservices.com/publickeys";
const FALLBACK_SERVICE_KEYS = Object.freeze([
  "MIICIjANBgkqhkiG9w0BAQEFAAOCAg8AMIICCgKCAgEAylB4B6m5lz7jwrcFz6Fd/fnfUhcvlxsTSn5kIK/2aGG1C3kMy4VjhwlxF6BFUSnfxhNswPjh3ZitkBxEAFY25uzkJFRwHwVA9mdwjashXILtR6OqdLXXFVyUPIURLOSWqGNBtb08EN5fMnG8iFLgEJIBMxs9BvF3s3/FhuHyPKiVTZmXY0WY4ZyYqvoKR+XjaTRPPvBsDa4WI2u1zxXMeHlodT3lnCzVvyOYBLXL6CJgByuOxccJ8hnXfF9yY4F0aeL080Jz/3+EBNG8RO4ByhtBf4Ny8NQ6stWsjfeUIvH7bU/4zCYcYOq4WrInXHqS8qruDmIl7P5XXGcabuzQstPf/h2CRAUpP/PlHXcMlvewjmGU6MfDK+lifScNYwjPxRo4nKTGFZf/0aqHCh/EAsQyLKrOIYRE0lDG3bzBh8ogIMLAugsAfBb6M3mqCqKaTMAf/VAjh5FFJnjS+7bE+bZEV0qwax1CEoPPJL1fIQjOS8zj086gjpGRCtSy9+bTPTfTR/SJ+VUB5G2IeCItkNHpJX2ygojFZ9n5Fnj7R9ZnOM+L8nyIjPu3aePvtcrXlyLhH/hvOfIOjPxOlqW+O5QwSFP4OEcyLAUgDdUgyW36Z5mB285uKW/ighzZsOTevVUG2QwDItObIV6i8RCxFbN2oDHyPaO5j1tTaBNyVt8CAwEAAQ==",
  "MIICIjANBgkqhkiG9w0BAQEFAAOCAg8AMIICCgKCAgEAt4t9NPuu7cktclnaH7eZj0omkLcJHeLz5MKsyJEntHZ0INtuBjSSul3Pp3pBeJN8k3ADdcdBLUN90bcAi7WsQqTx3Ft363q3W7TbM8j2iTEdp/0uVspoRt/DP1tkaWFs/w2WwUv9jbVoBUzfUc4pSTIxRwdjmqjZQfvjwKNDbOx3IhP2H0WXodbISejPi1wBZqNW4m1rnZAXp/EpUguxA8mobCa4vUCBkyFDyXdl69/wUSJHyCPmgcMJ364OlAhIqtwVPShBZObvrK/f0BYk6ShJD3N7TFDatSYsIIdcTKRknaIm91s+EsMrdB9U4Yw+ZJ/pyCB4S3vk8zfDCnb0DWIxYH3/EMzaxl77djmTmMzi/JDITup5z3jfWtRZmrAhU2/+W5IO5hEpo3/bCS9PXIY5xb41Lmp2ZO8dXKtyD66Chchy0W129n8vPl2GIruOdrxsjZAHnneyAb9jm0uaGaphwnEnuecX/qgHY6ZMtayvLLsPst8PO6R1vufMy8WqjK+j7LnC1krL7CPDg0NEhyQTmw5l+NCNjSlvB1juM9V4PARg0bYCOkGXm7ydRCjSSH8CJXZpwnd5cBB5WKAX3KPzutRgMi/LFwNSMZzFuUyXaYOZPpD259yqph1LmGqegEdDriACVU+dVEONFMm8eIuBofe7ljmsAFKW9BINwK0CAwEAAQ=="
]);
const CHALLENGE_LIFETIME_MS = 60_000;
const CERTIFICATE_GRACE_MS = 8 * 60 * 60_000;
const FALLBACK_KEY_RETRY_MS = 60 * 60_000;
const MAX_AUTH_REQUEST_BYTES = 16_384;
let cachedKeys = null;
let keysExpireAt = 0;
let keySource = "none";
let lastKeyRefreshAt = 0;
const KEY_REFRESH_RETRY_MS = 60_000;

export class AuthNonce {
  constructor(state, env={}) {
    this.env=env;
    this.state = state;
    this.admission = null;
  }

  async fetch(request) {
    const url = new URL(request.url);
    if (request.method === "POST" && url.pathname === "/create") {
      const value = await request.json();
      await this.state.storage.put("challenge", value);
      await this.state.storage.setAlarm(value.expiresAt);
      return new Response(null, { status: 204 });
    }
    if (request.method === "POST" && url.pathname === "/consume") {
      const stored = await this.state.storage.transaction(async storage => {
        const value = await storage.get("challenge");
        await storage.delete("challenge");
        return value;
      });
      return Response.json(stored ?? null);
    }
    // One named object provides a global admission ceiling before allocating nonces.
    if (request.method === "POST" && url.pathname === "/admit") {
      const {phase, minecraftSession} = await request.json();
      if (!Object.hasOwn(SERVICE_BUDGETS, phase)) return new Response(null, {status:400});
      if (!this.admission) {
        const budgeted=budgetState(this.state,"admission");
        this.usage=budgeted.usage;this.admission=new ReservedAdmission(budgeted.state.storage);
      }
      const budget = SERVICE_BUDGETS[phase];
      const now = Date.now();
      if (minecraftSession === true && (await this.sessionPausedUntil(now)) > now)
        return new Response(null,{status:503});
      let result;
      try {
        result = await this.admission.take(phase, budget, now);
        if (!result.retry && phase === "challenge") this.usage?.charge(4); // nonce put, alarm and eventual deletion
      } catch(error) { if(error instanceof RequestError)return errorResponse(error); throw error; }
      if (result.retry) diagnostic('service-limit', {reason:result.reason,stage:phase,retrySeconds:result.retry});
      return new Response(null, {status:result.retry ? 429 : 204,
        headers:result.retry ? {'retry-after':String(result.retry),'x-safari-limit-reason':'burst-'+phase} : {}});
    }
    if (request.method === 'POST' && url.pathname === '/pause-session-service') {
      const until = Date.now()+30000;
      await this.state.storage.put('sessionUnavailableUntil',until);
      this.pausedUntil = until; this.checkedAt = Date.now();
      return new Response(null,{status:204});
    }
    return new Response(null, { status: 404 });
  }

  async sessionPausedUntil(now) {
    if (this.checkedAt === undefined || now-this.checkedAt >= 1000) {
      this.pausedUntil = await this.state.storage.get("sessionUnavailableUntil") ?? 0;
      this.checkedAt = now;
    }
    return this.pausedUntil;
  }
  async alarm() {
    this.checkedAt = undefined;
    await this.state.storage.deleteAll();
  }
}

async function limitAuthentication(request, env, phase, method) {
  const address = request.headers.get("cf-connecting-ip") ?? "unknown";
  const rate = await env.AUTH_RATE_LIMIT.limit({ key: `${phase}:${address}` });
  if (!rate.success) throw new RequestError(429, "rate_limited", "Too many authentication requests");
  const admission = await env.AUTH_NONCE.get(env.AUTH_NONCE.idFromName('auth-admission-v1'))
    .fetch('https://auth.internal/admit', {method:'POST',body:JSON.stringify({phase,minecraftSession:method==='minecraft-session'})});
  if (admission.status === 503) throw new RequestError(503,'session_service_unavailable','Minecraft authentication is temporarily unavailable');
  if (!admission.ok) throw admissionError(admission);
}

async function accountAuthentication(env, subject, phase) {
  const rate = await env.AUTH_ACCOUNT_RATE_LIMIT.limit({key:`${phase}:${subject}`});
  if (!rate.success) throw new RequestError(429,'rate_limited','Too many account authentication requests');
}

async function authenticatedSession(env, subject, trace) {
  // All methods share UUID-derived budgets. UUID compatibility is NOT identity proof.
  trace.stage = 'account-limit';
  await accountAuthentication(env, subject, 'session');
  trace.stage = 'issue-token';
  return {token:await issueToken(env,subject),expiresAt:Date.now()+15*60000,expiresInSeconds:900};
}

/** Explicitly approved compatibility mode: UUIDs are claimed, never verified accounts. */
export async function createUuidSession(request, env, trace = {}) {
  trace.stage = 'session-limit';
  await limitAuthentication(request, env, 'session', 'uuid');
  trace.stage = 'session-body';
  const body = await readJsonBounded(request, 512);
  const uuid = normalizeUuid(body?.uuid);
  if (uuid === null) throw new RequestError(400, 'invalid_uuid', 'A valid player UUID is required');
  // No username, profile key, access token, or external verification is requested.
  return authenticatedSession(env, await hmac(env.IDENTITY_HMAC_SECRET, uuid), trace);
}

export async function minecraftServerId(uuid, clientNonce, challenge) {
  const bytes = new TextEncoder().encode(`SafariUtils-Minecraft-Auth-v1\n${uuid}\n${clientNonce}\n${challenge}`);
  const hash = new Uint8Array(await crypto.subtle.digest('SHA-256',bytes));
  return Array.from(hash.subarray(0,20),v=>v.toString(16).padStart(2,'0')).join('');
}

export async function createChallenge(request, env, trace = {}, method = 'profile-key') {
  trace.stage = 'challenge-limit';
  await limitAuthentication(request, env, "challenge", method);
  trace.stage = 'challenge-body';
  const body = await readJson(request);
  const uuid = normalizeUuid(body?.uuid);
  if (uuid === null) throw new RequestError(400, "invalid_uuid", "A valid player UUID is required");
  if (method === 'minecraft-session' && !/^[0-9a-f]{64}$/.test(body.clientNonce ?? ''))
    throw new RequestError(400,'invalid_authentication','Authentication data is invalid');
  const challengeId = crypto.randomUUID().replaceAll("-", "");
  const challenge = crypto.randomUUID().replaceAll("-", "") + crypto.randomUUID().replaceAll("-", "");
  const expiresAt = Date.now() + CHALLENGE_LIFETIME_MS;
	const subject = await hmac(env.IDENTITY_HMAC_SECRET, uuid);
  const serverId = method === 'minecraft-session' ? await minecraftServerId(uuid,body.clientNonce,challenge) : undefined;
  const nonce = env.AUTH_NONCE.get(env.AUTH_NONCE.idFromName(challengeId));
  await nonce.fetch("https://auth.internal/create", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ subject, challenge, expiresAt, method, serverId })
  });
  return { challengeId, challenge, expiresAt, serverId };
}

export async function createSession(request, env, trace = {}, method = 'profile-key') {
  // Invalid/random nonce IDs must not permit unlimited Durable Object reads or crypto work.
  // Separate phase budgets leave room for completing an admitted challenge.
  trace.stage = 'session-limit';
  await limitAuthentication(request, env, "session", method);
  trace.stage = 'session-body';
  const body = await readJson(request);
  const uuid = normalizeUuid(body?.uuid);
  if (uuid === null || !/^[0-9a-f]{32}$/.test(body?.challengeId ?? "")) {
    throw new RequestError(400, "invalid_authentication", "Authentication data is invalid");
  }
  const subject = await hmac(env.IDENTITY_HMAC_SECRET, uuid);
  trace.stage = 'nonce';
  const nonce = env.AUTH_NONCE.get(env.AUTH_NONCE.idFromName(body.challengeId));
  const consumed = await nonce.fetch("https://auth.internal/consume", { method: "POST" });
  const challenge = await consumed.json();
  if (challenge === null || !constantTime(challenge.subject, subject)
		|| challenge.expiresAt <= Date.now() || (challenge.method ?? 'profile-key') !== method) {
    throw new RequestError(401, "expired_challenge", "Authentication challenge expired");
  }

  if (method === 'minecraft-session') {
    trace.stage = 'minecraft-session';
    const username = await verifyMinecraftSession(uuid, body.username, challenge.serverId, env);
    trace.username = username;
    // Charge account admission only AFTER proof, so strangers cannot exhaust a victim's UUID budget.
    return authenticatedSession(env, subject, trace);
  }

  trace.stage = 'certificate-age';
  const expiresAt = Number(body.expiresAt);
  if (!Number.isSafeInteger(expiresAt) || expiresAt + CERTIFICATE_GRACE_MS < Date.now()) {
    throw new RequestError(401, "invalid_certificate", "Minecraft profile certificate is invalid");
  }
  trace.stage = 'certificate-key';
  let publicKey;
  try {
    publicKey = fromBase64(body.publicKey);
  } catch {
    throw new RequestError(401, "invalid_certificate", "Minecraft profile certificate is invalid");
  }
  trace.stage = 'certificate-signature';
  let certificateValid;
  try {
    certificateValid = await verifyCertificate(uuid, expiresAt, body.publicKey,
      body.keySignature);
  } catch (error) {
    if (error instanceof RequestError) throw error;
    throw new RequestError(401, "invalid_certificate",
      "Minecraft profile certificate could not be verified");
  }
  if (!certificateValid) {
    throw new RequestError(401, "invalid_certificate",
      "Minecraft profile certificate is not trusted");
  }
  trace.stage = 'proof';
  let proofValid;
  try {
    proofValid = await verifyRsaSha256(publicKey, fromBase64(body.proof),
      authProofPayload(body.challengeId, challenge.challenge));
  } catch {
    throw new RequestError(401, "invalid_proof", "Minecraft profile proof could not be verified");
  }
  if (!proofValid) {
    throw new RequestError(401, "invalid_proof", "Minecraft profile proof is invalid");
  }

  return authenticatedSession(env, subject, trace);
}

async function verifyMinecraftSession(uuid, username, serverId, env) {
  if (typeof username !== 'string' || !/^[A-Za-z0-9_]{1,16}$/.test(username)
      || typeof serverId !== 'string' || !/^[0-9a-f]{40}$/.test(serverId))
    throw new RequestError(400,'invalid_authentication','Authentication data is invalid');
  // Do not bind to an IP: VPNs and split client/service routes are valid.
  let response;
  try {
    response = await fetch(minecraftSessionRequest(username, serverId));
  } catch {
    diagnostic('session-service',{reason:'network-failed'});
    await pauseSessionService(env);
    throw new RequestError(503,'session_service_unavailable','Minecraft authentication is temporarily unavailable');
  }
  if (response.status === 204 || response.status === 404) {
    await response.body?.cancel();
    throw new RequestError(401,'invalid_minecraft_session','Minecraft session could not be verified');
  }
  if (response.status !== 200) {
    diagnostic('session-service',{reason:'http-failed',status:response.status,...await upstreamFailure(response)});
    await pauseSessionService(env);
    throw new RequestError(503,'session_service_unavailable','Minecraft authentication is temporarily unavailable');
  }
  let profile;
  try { profile = await readJsonBounded(response,16384,8000); }
  catch {
    diagnostic('session-service',{reason:'malformed',status:response.status});
    await pauseSessionService(env);
    throw new RequestError(503,'session_service_unavailable','Minecraft authentication is temporarily unavailable');
  }
  if (normalizeUuid(profile?.id) !== uuid || typeof profile?.name !== 'string'
      || !/^[A-Za-z0-9_]{1,16}$/.test(profile.name) || profile.name.toLowerCase() !== username.toLowerCase())
    throw new RequestError(401,'invalid_minecraft_session','Minecraft session could not be verified');
  return profile.name;
}

async function pauseSessionService(env) {
  // Bounded global cooldown; no supplied UUID keys and no interference with legacy auth.
  try {
    await env.AUTH_NONCE.get(env.AUTH_NONCE.idFromName('auth-admission-v1'))
      .fetch('https://auth.internal/pause-session-service',{method:'POST'});
  } catch { /* Preserve the original fail-closed authentication result. */ }
}

export function minecraftSessionRequest(username, serverId) {
  const url = new URL('https://sessionserver.mojang.com/session/minecraft/hasJoined');
  url.searchParams.set('username',username);
  url.searchParams.set('serverId',serverId);
  // Workers has no redirect:error mode; manual + strict 200/204 handling fails closed.
  return new Request(url, {redirect:'manual',cache:'no-store',signal:AbortSignal.timeout(8000),
    headers:{accept:'application/json','user-agent':'SafariUtils-Backend/1'}});
}

export async function authenticationHealth() {
  const keys = await serviceKeys();
  const decoded = keys.map(value => derFromServiceKey(value));
  return {
    status: decoded.length > 0 && decoded.every(validRsaSubjectPublicKeyInfo) ? "ok" : "error",
    certificateKeys: decoded.length,
    source: keySource
  };
}

async function verifyCertificate(uuid, expiresAt, publicKey, signature) {
  const payload = certificatePayload(uuid, expiresAt, publicKey);
  const signed = fromBase64(signature);
  if (await verifyWithServiceKeys(await serviceKeys(), payload, signed)) return true;
  const now = Date.now();
  if (now - lastKeyRefreshAt < KEY_REFRESH_RETRY_MS) return false;
  lastKeyRefreshAt = now;
  return verifyWithServiceKeys(await serviceKeys(true), payload, signed);
}

async function verifyWithServiceKeys(keys, payload, signed) {
  for (const encoded of keys) {
    try {
      if (await verifyMinecraftCertificate(derFromServiceKey(encoded), signed, payload)) return true;
    } catch {
      // Ignore a malformed service key and try the remaining current keys.
    }
  }
  return false;
}

async function serviceKeys(force = false) {
  if (!force && cachedKeys !== null && Date.now() < keysExpireAt) return cachedKeys;
  let response;
  try {
    response = await fetch(MOJANG_KEYS, {
      headers: { accept: "application/json", "user-agent": "SafariUtils-API" },
      signal: AbortSignal.timeout(8_000)
    });
  } catch (error) {
    diagnostic('service-keys', {reason:'network-failed'});
    return useFallbackKeys();
  }
  if (!response.ok) {
    diagnostic('service-keys', {reason:'http-failed',status:response.status,...await upstreamFailure(response)});
    return useFallbackKeys();
  }
  let root;
  try {
    root = await response.json();
  } catch (error) {
    diagnostic('service-keys', {reason:'malformed'});
    return useFallbackKeys();
  }
  const fetched = Array.isArray(root?.playerCertificateKeys)
    ? root.playerCertificateKeys.map(value => value?.publicKey).filter(value => typeof value === "string")
    : [];
  if (fetched.length === 0) return useFallbackKeys();
  cachedKeys = fetched;
  keySource = "live";
  diagnostic('service-keys', {result:'live',count:fetched.length});
  keysExpireAt = Date.now() + 24 * 60 * 60_000;
  return cachedKeys;
}

function useFallbackKeys() {
  cachedKeys = FALLBACK_SERVICE_KEYS;
  keySource = "bundled";
  diagnostic('service-keys', {result:'fallback'});
  keysExpireAt = Date.now() + FALLBACK_KEY_RETRY_MS;
  return cachedKeys;
}

async function readJson(request) {
  return readJsonBounded(request, MAX_AUTH_REQUEST_BYTES);
}
