// Never serialize requests, responses or exceptions. Only a verified Minecraft name is allowed.
const ENUMS = new Set(`request auth-challenge auth-session uuid-session service-limit players sync market health unknown
 json html other empty azure cloudflare hit miss coalesced dynamic bypass expired stale revalidated request-blocked access-denied forbidden invalid-session unreadable
 reservation-unused batch-commit batch-failed checkpoint reports lookup-window lookup-concurrent sync-room-full coordination-unavailable sampled storage-usage storage_budget coordination admission market daily-budget day-budget minute-budget data session challenge service_unavailable fresh unavailable collecting waiting
 runtime cpu-limit memory-limit exception canceled
 ingress token client-limit handler challenge-limit session-limit challenge-body session-body nonce
 minecraft-challenge minecraft-auth minecraft-session session-service session_service_unavailable invalid_minecraft_session
 certificate-age certificate-key certificate-signature proof issue-token ok rejected internal_error
 invalid_uuid invalid_authentication expired_challenge invalid_certificate invalid_proof unauthorized
 rate_limited invalid_json request_timeout request_too_large invalid_request invalid_players invalid_roster
 invalid_lobby identity_mismatch upgrade_required invalid_content_type not_found upstream cache
 refresh-failed stale-fallback upstream-account sync-reconnect sync-concurrent sync-cooldown sync-global
 ingress-rate service-rate client-rate auth-rate auth-account-rate service-burst burst-challenge burst-session burst-sync burst-data storage-budget
 account-limit service-keys network-failed http-failed malformed fallback live auction scan-failed published
 hotspot reconciliation-pending reconciliation-recovered finalized conflict membership-reset capacity stale-membership websocket closed transport-error suppressed auction_shape auction_age auction_generation_changed
 auction_price auction_count auction_scan_deadline auction_scan_bytes auction_incomplete auction_invalid_response auction_generation_wait sales partial auction_sales_unavailable auction_sales_shape auction_history_bytes`.split(/\s+/));
for (const status of [400,401,403,404,408,429,500,502,503,504]) ENUMS.add(`auction_http_${status}`);
const KNOWN_FAILURES = new Map([
  ['Hypixel rate limit reached','upstream-throttled'],
  ['Hypixel requests are temporarily paused','upstream-paused'],
  ['Hypixel requests are busy','upstream-busy'],
  ['Hypixel request reserve reached','upstream-reserve'],
  ['Hypixel request reserve reached (local rolling window)','upstream-window'],
  ['Hypixel rejected the application key','upstream-key-rejected'],
  ['The application API key is not configured','upstream-key-missing'],
  ['Hypixel returned incomplete data after retry','upstream-incomplete'],
  ['Hypixel returned incomplete JSON','upstream-json'],
  ['Hypixel response exceeded size limit','upstream-size'],
  ['Hypixel request was interrupted','upstream-network']
]);
for (const value of KNOWN_FAILURES.values()) ENUMS.add(value);
const safe = value => ENUMS.has(value) ? value : 'unknown';

// Fixed-size per-isolate budget, no per-user maps, timers, IO, or additional network work.
export function createDiagnostics(emit = value => console.log(JSON.stringify(value)), clock = Date.now) {
  let window = 0, count = 0, suppressed = 0;
  return function log(event, fields = {}) {
    try {
      const now = clock();
      if (now - window >= 60000 || window === 0) {
        if (suppressed) emit({kind:'diagnostic',event:'suppressed',count:suppressed});
        window = now; count = 0; suppressed = 0;
      }
      if (count++ >= 240) { suppressed = Math.min(1000000,suppressed+1); return; }
      const record = {kind:'diagnostic',event:safe(event),time:now};
      for (const name of ['route','stage','reason','result','bodyKind','edge','cacheStatus','bodyClass']) if (fields[name] !== undefined) record[name]=safe(fields[name]);
      for (const name of ['status','elapsedMs','groups','products','count','bytes','retrySeconds','pages','ageMs','limit'])
        if (Number.isSafeInteger(fields[name]) && fields[name]>=0) record[name]=Math.min(fields[name],100000000);
      if (typeof fields.username === 'string' && /^[A-Za-z0-9_]{1,16}$/.test(fields.username))
        record.username=fields.username;
      if (typeof fields.requestId === 'string' && /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(fields.requestId))
        record.requestId=fields.requestId;
      emit(record);
    } catch { /* Diagnostics must never change request/response behavior. */ }
  };
}
export const diagnostic = createDiagnostics();
export function failureReason(error) {
  if(error?.status===429 && ENUMS.has(error.reason))return error.reason;
  return KNOWN_FAILURES.get(error?.message) ?? (ENUMS.has(error?.code) ? error.code : 'internal_error');
}
export function routeName(path) {
  return ({'/v1/auth/challenge':'auth-challenge','/v1/auth/session':'auth-session',
    '/v1/auth/uuid/session':'uuid-session',
    '/v1/safari/players':'players','/v1/sync':'sync','/v1/market/auctions':'market','/v2/market/auctions':'market','/v1/health':'health',
    '/v1/auth/minecraft/challenge':'minecraft-challenge','/v1/auth/minecraft/session':'minecraft-auth'})[path] ?? 'unknown';
}
