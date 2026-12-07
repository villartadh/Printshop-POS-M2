// Synthetic-only hosted connectivity. The origin is pinned to the owner's
// private pilot. Never persist credentials or forward arbitrary URLs.
export const HOSTED_PILOT_ORIGIN='https://printshop-pos-m2-sync.shortmaple1.chatgpt.site';
const uuid=/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
type PilotInput={outer:string;device:string;id:string;value?:number};
export async function hostedPilot(input:unknown,transport:typeof fetch=fetch){
  const p=input as Partial<PilotInput>|null;
  if(!p||typeof p!=='object'||Array.isArray(p)||Object.keys(p).some(k=>!['outer','device','id','value'].includes(k))||
    typeof p.outer!=='string'||! /^[A-Za-z0-9._~+\/-]{1,4096}={0,2}$/.test(p.outer)||
    typeof p.device!=='string'||! /^[0-9a-f]{64}$/.test(p.device)||typeof p.id!=='string'||!uuid.test(p.id)||
    (p.value!==undefined&&(!Number.isSafeInteger(p.value)||p.value<1||p.value>100)))throw new Error('Invalid hosted pilot input');
  const write=p.value!==undefined;
  try{
    const result=await transport(HOSTED_PILOT_ORIGIN+'/api/pilot/device-probe'+(write?'':'?id='+p.id),{
      method:write?'POST':'GET',redirect:'error',cache:'no-store',signal:AbortSignal.timeout(15000),
      headers:{'OAI-Sites-Authorization':'Bearer '+p.outer,Authorization:'Bearer '+p.device,Accept:'application/json',...(write?{'Content-Type':'application/json'}:{})},
      ...(write?{body:JSON.stringify({id:p.id,value:p.value})}:{})
    });
    if(result.status!==200&&!(write&&result.status===201))return {status:result.status===401||result.status===403?'unauthorized':result.status===409?'conflict':result.status===404?'not_found':'unavailable'};
    if(!/^application\/json(?:;|$)/i.test(result.headers.get('content-type')||'')||!result.body)throw Error();
    const reader=result.body.getReader();let length=0;const chunks:Uint8Array[]=[];
    for(;;){const r=await reader.read();if(r.done)break;length+=r.value.byteLength;if(length>2048){await reader.cancel();throw Error();}chunks.push(r.value);}
    const row=JSON.parse(new TextDecoder('utf-8',{fatal:true}).decode(Buffer.concat(chunks)));
    if(Object.keys(row).sort().join(',')!==(write?'actorId,createdAt,id,status,value':'actorId,createdAt,id,value')||row.id!==p.id||!uuid.test(row.actorId)||!Number.isSafeInteger(row.value)||row.value<1||row.value>100||!Number.isFinite(Date.parse(row.createdAt))||
      (write&&(row.value!==p.value||row.status!==(result.status===201?'applied':'duplicate'))))throw Error();
    return {status:write?row.status:'read',id:row.id,value:row.value,actorId:row.actorId,createdAt:row.createdAt};
  }catch{return {status:'unavailable'};}
}
