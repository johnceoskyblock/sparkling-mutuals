import {RequestError} from './contract.js';

// Cheap per-location gates before parsing, crypto, or Durable Object work.
// Not a billing cap: requests already reached the Worker, and edge counters are regional.
export async function ingressLimit(request, env) {
  const address = request.headers.get('cf-connecting-ip') ?? 'unknown';
  if (!(await env.INGRESS_RATE_LIMIT.limit({key:address})).success)
    throw new RequestError(429,'rate_limited','Too many service requests; retry shortly');
  if (!(await env.SERVICE_RATE_LIMIT.limit({key:'service-v1'})).success)
    throw new RequestError(429,'rate_limited','SafariUtils service is temporarily busy');
}

// Global burst control. Cloudflare enforces account-wide daily quotas.
// Legacy daily request reservations are retained but no longer treated as billed writes.
export async function serviceAdmission(env, phase) {
  const response = await env.AUTH_NONCE.get(env.AUTH_NONCE.idFromName('auth-admission-v1'))
    .fetch('https://auth.internal/admit',{method:'POST',body:JSON.stringify({phase})});
  if (!response.ok) throw admissionError(response);
}

export function admissionError(response) {
  if (response.status !== 429)
    return new RequestError(503,'service_unavailable','SafariUtils service is temporarily unavailable');
  const seconds = Number(response.headers.get('retry-after'));
  return new RequestError(429,'rate_limited','SafariUtils service allowance temporarily exhausted',
    Number.isFinite(seconds) && seconds > 0 ? Math.min(86400,Math.ceil(seconds)) : 60, response.headers.get("x-safari-limit-reason") ?? "");
}

export const SERVICE_BUDGETS = Object.freeze({
  challenge:{minute:240}, session:{minute:240},
  data:{minute:1200}, sync:{minute:120}
});
