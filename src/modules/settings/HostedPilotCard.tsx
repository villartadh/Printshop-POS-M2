import React,{useEffect,useRef,useState} from 'react';
import {apiRequest} from '../../services/apiClient.ts';
import {Button,Card,Input} from '../../components/ui/Primitives.tsx';
type Result={status:string;id?:string;value?:number;actorId?:string};
const testMessages: Record<string, string> = {
  applied: 'Test record saved. Choose Read test record to check it.',
  duplicate: 'This test record was already saved. Read it to confirm the value.',
  read: 'Test record found.',
  unauthorized: 'Access denied. Check both access keys with your administrator.',
  conflict: 'This ID already has another value. Read it first or create a new test ID.',
  not_found: 'No test record found. Check the ID or send a new test record.',
  unavailable: 'Could not confirm the result. Check your connection and keys, then read the same test ID.',
};

export function HostedPilotCard(){
  const [outer,setOuter]=useState(''),[device,setDevice]=useState(''),[id,setId]=useState(''),[value,setValue]=useState('17');
  const [result,setResult]=useState<Result|null>(null),[busy,setBusy]=useState(false);
  const epoch=useRef(0);
  useEffect(()=>()=>{epoch.current++;},[]);
  const ready = Boolean(outer && device && id);
  const validValue = Number.isInteger(Number(value)) && Number(value) >= 1 && Number(value) <= 100;
  async function send(write:boolean){
    if(!ready || busy || (write && !validValue))return;
    const n=++epoch.current;setBusy(true);setResult(null);
    try{const r=await apiRequest<Result>('/api/sync/hosted-pilot',{method:'POST',body:JSON.stringify({outer,device,id,...(write?{value:Number(value)}:{})})});
      if(n===epoch.current)setResult(r);
    }catch{if(n===epoch.current)setResult({status:'unavailable'});}
    finally{if(n===epoch.current)setBusy(false);}
  }
  function clear(){epoch.current++;setOuter('');setDevice('');setId('');setResult(null);setBusy(false);}
  return <Card className="space-y-3">
    <h2 className="text-sm font-semibold">Test the connection with sample data</h2>
    <p className="text-xs">For administrators. Enter both access keys, then choose New test ID or paste an existing ID. Only test data is sent. Clear the keys when finished.</p>
    <Input label="Private server access key" type="password" autoComplete="off" value={outer} onChange={e=>setOuter(e.target.value)}/>
    <Input label="Windows device access key" type="password" autoComplete="off" value={device} onChange={e=>setDevice(e.target.value)}/>
    <Input label="Test record ID" value={id} onChange={e=>setId(e.target.value)}/>
    <Input label="Test value (1–100)" type="number" min="1" max="100" error={!validValue ? 'Enter a whole number from 1 to 100 to send a test.' : undefined} value={value} onChange={e=>setValue(e.target.value)}/>
    <div className="flex flex-wrap gap-2"><Button variant="outline" disabled={busy} onClick={()=>{setId(crypto.randomUUID());setResult(null);}}>New test ID</Button>
    <Button disabled={busy || !ready || !validValue} onClick={()=>void send(true)}>Send test record</Button>
    <Button variant="outline" disabled={busy || !ready} onClick={()=>void send(false)}>Read test record</Button>
    <Button variant="outline" onClick={clear}>Clear access keys</Button></div>
    {busy && <p role="status">Checking the connection…</p>}
    {result&&<p role="status" className="break-words">{testMessages[result.status] ?? testMessages.unavailable}{result.id?' · ID '+result.id+' · value '+result.value:''}</p>}
  </Card>;
}
