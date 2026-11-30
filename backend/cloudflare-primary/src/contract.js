export const SCHEMA_VERSION = 1;
export const MAX_PLAYERS = 4;
export const MAX_REQUEST_BYTES = 2048;

/** Shared ingress bound for both authentication and player requests, including chunked bodies. */
export async function readJsonBounded(request, maximumBytes, timeoutMillis = 10_000) {
  if (Number(request.headers.get("content-length")) > maximumBytes)
    throw new RequestError(413, "request_too_large", "Request body is too large");
  if (request.body === null) throw new RequestError(400, "invalid_json", "Request body is not valid JSON");
  const reader = request.body.getReader();
  const chunks = [];
  let size = 0, timer;
  const deadline = new Promise((_, reject) => {
    timer = setTimeout(() => reject(new RequestError(408, "request_timeout", "Request body timed out")), timeoutMillis);
  });
  try {
    for (;;) {
      const { done, value } = await Promise.race([reader.read(), deadline]);
      if (done) break;
      size += value.byteLength;
      if (size > maximumBytes) throw new RequestError(413, "request_too_large", "Request body is too large");
      chunks.push(value);
    }
    const bytes = new Uint8Array(size);
    let offset = 0;
    for (const chunk of chunks) { bytes.set(chunk, offset); offset += chunk.byteLength; }
    return JSON.parse(new TextDecoder("utf-8", { fatal: true }).decode(bytes));
  } catch (error) {
    void reader.cancel().catch(() => {});
    if (error instanceof RequestError) throw error;
    throw new RequestError(400, "invalid_json", "Request body is not valid JSON");
  } finally {
    clearTimeout(timer);
    reader.releaseLock();
  }
}

const UUID = /^[0-9a-f]{32}$/;
const INSTALL_ID = /^[0-9a-f]{32}$/;

export class RequestError extends Error {
  constructor(status, code, message, retryAfterSeconds = 60, reason = "") {
    super(message);
    this.name = "RequestError";
    this.status = status;
    this.reason = reason;
    this.code = code;
    this.retryAfterSeconds = Number.isFinite(retryAfterSeconds)
      ? Math.max(1, Math.min(86400, Math.ceil(retryAfterSeconds))) : 60;
  }
}

export function normalizeUuid(value) {
  if (typeof value !== "string") return null;
  const compact = value.replaceAll("-", "").toLowerCase();
  return UUID.test(compact) ? compact : null;
}

export function normalizeInstallId(value) {
  if (typeof value !== "string") return null;
  const compact = value.replaceAll("-", "").toLowerCase();
  return INSTALL_ID.test(compact) ? compact : null;
}

export function parsePlayerRequest(value) {
  if (value === null || typeof value !== "object" || Array.isArray(value)) {
    throw new RequestError(400, "invalid_request", "Expected a JSON object");
  }
  if (!Array.isArray(value.uuids) || value.uuids.length < 1 || value.uuids.length > MAX_PLAYERS) {
    throw new RequestError(400, "invalid_players", "Expected between one and four UUIDs");
  }

  const uuids = [];
  const seen = new Set();
  for (const valueUuid of value.uuids) {
    const uuid = normalizeUuid(valueUuid);
    if (uuid === null) throw new RequestError(400, "invalid_uuid", "A player UUID is invalid");
    if (seen.has(uuid)) continue;
    seen.add(uuid);
    uuids.push(uuid);
  }
  if (uuids.length === 0) throw new RequestError(400, "invalid_players", "No unique UUIDs were supplied");
  return Object.freeze(uuids);
}

export function jsonResponse(value, status = 200, extraHeaders = {}) {
  return new Response(JSON.stringify(value), {
    status,
    headers: {
      "content-type": "application/json; charset=utf-8",
      "cache-control": "no-store",
      ...extraHeaders
    }
  });
}

export function errorResponse(error) {
  const known = error instanceof RequestError;
  return jsonResponse({
    schema: SCHEMA_VERSION,
    error: known ? error.code : "internal_error",
    message: known ? error.message : "The SafariUtils API could not complete the request"
  }, known ? error.status : 500, known && error.status === 429 ? { "retry-after": String(error.retryAfterSeconds), "x-safari-limit-reason": limitReason(error) }
    : known && error.code === 'session_service_unavailable' ? {'retry-after':'30'} : {});
}

const LIMIT_MESSAGES = new Map([
 ['Too many service requests; retry shortly','ingress-rate'],
 ['SafariUtils service is temporarily busy','service-rate'],
 ['Too many SafariUtils requests','client-rate'],
 ['Too many authentication requests','auth-rate'],
 ['Too many account authentication requests','auth-account-rate']
]);
const LIMIT_REASONS = new Set(['sync-reconnect','sync-concurrent','sync-global','sync-cooldown','upstream-account','lookup-window','lookup-concurrent','sync-room-full','service-burst','burst-challenge','burst-session','burst-sync','burst-data','storage-budget']);
export function limitReason(error) {
 if (error.code === "storage_budget") return "storage-budget";
 return LIMIT_REASONS.has(error.reason) ? error.reason : LIMIT_MESSAGES.get(error.message) ?? 'unspecified';
}
