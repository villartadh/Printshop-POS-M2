import React,{useEffect,useRef,useState} from 'react';
import {apiRequest} from '../../services/apiClient.ts';
import {Button,Card,Input} from '../../components/ui/Primitives.tsx';
type Result={status:string;id?:string;value?:number;actorId?:string};
export function HostedPilotCard(){
  const [outer,setOuter]=useState(''),[device,setDevice]=useState(''),[id,setId]=useState(''),[value,setValue]=useState('17');
  const [result,setResult]=useState<Result|null>(null),[busy,setBusy]=useState(false);
  const epoch=useRef(0);
  useEffect(()=>()=>{epoch.current++;},[]);
  async function send(write:boolean){
    if(!outer||!device||!id||busy)return;
    const n=++epoch.current;setBusy(true);setResult(null);
    try{const r=await apiRequest<Result>('/api/sync/hosted-pilot',{method:'POST',body:JSON.stringify({outer,device,id,...(write?{value:Number(value)}:{})})});
      if(n===epoch.current)setResult(r);
    }catch{if(n===epoch.current)setResult({status:'unavailable'});}
    finally{if(n===epoch.current)setBusy(false);}
  }
  function clear(){epoch.current++;setOuter('');setDevice('');setId('');setResult(null);setBusy(false);}
  return <Card className="space-y-3">
    <h2 className="text-sm font-semibold">Hosted device pilot — synthetic only</h2>
    <p className="text-xs">Connect to the private Printshop POS M2 server. No customer, inventory or financial data is sent. Credentials are held only on this screen; use a separately provisioned Windows credential.</p>
    <Input label="Private Sites access credential" type="password" autoComplete="off" value={outer} onChange={e=>setOuter(e.target.value)}/>
    <Input label="Windows device credential" type="password" autoComplete="off" value={device} onChange={e=>setDevice(e.target.value)}/>
    <Input label="Synthetic mutation ID" value={id} onChange={e=>setId(e.target.value)}/>
    <Input label="Synthetic value (1–100)" type="number" min="1" max="100" value={value} onChange={e=>setValue(e.target.value)}/>
    <div className="flex flex-wrap gap-2"><Button variant="outline" disabled={busy} onClick={()=>{setId(crypto.randomUUID());setResult(null);}}>New test ID</Button>
    <Button disabled={busy||!id||!outer||!device} onClick={()=>void send(true)}>Send test record</Button>
    <Button variant="outline" disabled={busy||!id||!outer||!device} onClick={()=>void send(false)}>Read test record</Button>
    <Button variant="outline" onClick={clear}>Clear credentials</Button></div>
    {result&&<p role="status">{result.status}{result.id?' · ID '+result.id+' · value '+result.value:''}</p>}
  </Card>;
}
