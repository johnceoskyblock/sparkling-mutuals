// Transport version is independent of aggregate payload version.
export const TRANSPORT_VERSION = 3;
export const TRANSPORT_FEATURE = 'efficient-transport-v1';
export function transportVersion(headers) {
  const raw=headers.get('x-safariutils-sync-protocol');
  return raw===null ? 1 : /^[1-3]$/.test(raw) ? Number(raw) : 0;
}
export function minimumTransport(env) {
  const value=Number(env.SYNC_MIN_PROTOCOL ?? 1);
  if(!Number.isInteger(value) || value<1 || value>TRANSPORT_VERSION)throw new Error('Invalid minimum sync protocol');
  return value;
}
export function completionRefresh(text) {
  try {
    const v=JSON.parse(text);
    return v?.version===1 && typeof v.runId==='string' && typeof v.visitId==='string'
      && Number.isSafeInteger(v.revision) && v.revision>0 ? v : null;
  } catch { return null; }
}
export function batchFrames(value, validate, previous) {
  if(value?.type!=='batch' || !Array.isArray(value.frames) || !value.frames.length || value.frames.length>8)return null;
  let sequence=previous;
  for(const frame of value.frames) {
    if(!['A','N','U','C','F'].includes(frame?.kind) || !validate(frame) || frame.sequence<=sequence)return null;
    sequence=frame.sequence;
  }
  return value.frames;
}
