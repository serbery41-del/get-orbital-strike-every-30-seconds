/** Defend state-changing browser requests from cross-origin forms and fetches.
 * This is not authentication and does not make public hosting safe. */
export function trustedWrite(request:Request, json=true):boolean {
 const origin=request.headers.get('origin');
 if(origin){
  try { if(new URL(origin).host!==request.headers.get('host'))return false; }
  catch { return false; }
 }
 if(json && !(request.headers.get('content-type')||'').toLowerCase().startsWith('application/json'))return false;
 return true;
}
