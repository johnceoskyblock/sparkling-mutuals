/** Bounded classification only. Never return response text, header values, URLs or identifiers. */
export async function upstreamFailure(response) {
  const contentType = (response.headers.get('content-type') ?? '').toLowerCase();
  const server = (response.headers.get('server') ?? '').toLowerCase();
  const cache = (response.headers.get('cf-cache-status') ?? '').toLowerCase();
  const result = {
    bodyKind:contentType.includes('json') ? 'json' : contentType.includes('html') ? 'html' : 'other',
    edge:response.headers.has('x-azure-ref') || server.includes('azure') ? 'azure'
      : server.includes('cloudflare') ? 'cloudflare' : 'unknown',
    cacheStatus:['hit','miss','dynamic','bypass','expired','stale','revalidated'].includes(cache) ? cache : 'unknown',
    bodyClass:'unknown', bytes:0
  };
  if (!response.body) {result.bodyKind='empty';return result;}
  const reader=response.body.getReader();
  let timer;
  const timeout=new Promise(resolve=>{timer=setTimeout(()=>resolve(null),500);});
  const chunks=[];
  try {
    while(result.bytes<4096) {
      const part=await Promise.race([reader.read(),timeout]);
      if (!part || part.done) break;
      const chunk=part.value.subarray(0,4096-result.bytes);
      chunks.push(chunk);result.bytes+=chunk.length;
    }
    const bytes=new Uint8Array(result.bytes);let offset=0;
    for(const chunk of chunks){bytes.set(chunk,offset);offset+=chunk.length;}
    const text=new TextDecoder().decode(bytes).toLowerCase();
    if(!result.bytes) result.bodyKind='empty';
    if(text.includes('the request is blocked') || text.includes('request blocked')) result.bodyClass='request-blocked';
    else if(text.includes('access denied')) result.bodyClass='access-denied';
    else if(text.includes('forbidden')) result.bodyClass='forbidden';
    else if(text.includes('invalid session')) result.bodyClass='invalid-session';
  } catch {result.bodyClass='unreadable';}
  finally {clearTimeout(timer);void reader.cancel().catch(()=>{});reader.releaseLock();}
  return result;
}
