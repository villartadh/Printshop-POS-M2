import React, { useEffect, useState } from 'react';
import { apiRequest } from '../../services/apiClient.ts';
import type { OffHoursSettings, OffHoursSnapshot } from '../../shared/offHoursStock.ts';
import { Button, Input, Select } from '../ui/Primitives.tsx';

export function OffHoursStock({online}:{online:boolean}) {
  const [open,setOpen]=useState(false);
  return <details className="border-t pt-3" onToggle={e=>setOpen(e.currentTarget.open)}>
    <summary className="cursor-pointer font-semibold">Off-hours stock alerts</summary>
    {open && (online ? <StockSettings /> : <p role="status">Reconnect to see the server’s off-hours alert history.</p>)}
  </details>;
}

const path='/api/inventory/off-hours';
const stamp=new Intl.DateTimeFormat('en-PH',{timeZone:'Asia/Manila',dateStyle:'medium',timeStyle:'short'});
function StockSettings(){
  const [snapshot,setSnapshot]=useState<OffHoursSnapshot|null>(null);
  const [draft,setDraft]=useState<OffHoursSettings|null>(null);
  const [busy,setBusy]=useState(false);
  const [error,setError]=useState('');
  useEffect(()=>{
    let active=true;
    apiRequest<OffHoursSnapshot>(path).then(value=>{
      if(active){setSnapshot(value);setDraft(value.settings);}
    }).catch(e=>{if(active)setError(e.message || 'Unable to load stock alerts.');});
    return ()=>{active=false;};
  },[]);
  const operate=async (url:string,init?:RequestInit,reset=false)=>{
    setBusy(true);setError('');
    try{
      const value=await apiRequest<OffHoursSnapshot>(url,init);
      setSnapshot(value);
      if(reset||!draft)setDraft(value.settings);
    }catch(e){setError(e instanceof Error?e.message:'Off-hours stock alert operation failed.');}
    finally{setBusy(false);}
  };
  return <section aria-label="Off-hours stock alerts" className="mt-2 space-y-2">
    <p className="text-xs text-[var(--pos-text-muted)]">The running POS server checks critical available stock once a minute. Alerts appear here only, not by email. The schedule uses Philippine time.</p>
    {error&&<p role="alert">{error}</p>}
    {draft && snapshot && <form className="space-y-2" onSubmit={e=>{
      e.preventDefault();
      void operate(path,{method:'PUT',body:JSON.stringify(draft)},true);
    }}>
      <fieldset disabled={busy} className="space-y-2">
        <label className="flex gap-2"><input type="checkbox" checked={draft.enabled}
          onChange={e=>setDraft({...draft,enabled:e.target.checked})}/> Monitor off-hours stock</label>
        <div className="grid grid-cols-2 gap-2">
          <Input type="time" label="Opens (Philippine time)" required value={draft.opens} onChange={e=>setDraft({...draft,opens:e.target.value})}/>
          <Input type="time" label="Closes (Philippine time)" required value={draft.closes} onChange={e=>setDraft({...draft,closes:e.target.value})}/>
        </div>
        <label className="flex gap-2"><input type="checkbox" checked={draft.weekdays}
          onChange={e=>setDraft({...draft,weekdays:e.target.checked})}/> Outside weekday business hours</label>
        <label className="flex gap-2"><input type="checkbox" checked={draft.weekends}
          onChange={e=>setDraft({...draft,weekends:e.target.checked})}/> All day Saturday and Sunday</label>
        <Select label="Alert threshold" value={draft.triggerMode}
          options={[
            {value:'below_minimum',label:'Below the minimum'},
            {value:'at_or_below_minimum',label:'At or below the minimum'},
          ]}
          onChange={e=>setDraft({...draft,triggerMode:e.target.value==='at_or_below_minimum'
            ? 'at_or_below_minimum' : 'below_minimum'})}/>
        <label className="flex gap-2"><input type="checkbox" checked={draft.cooldownMinutes!==null}
          onChange={e=>setDraft({...draft,cooldownMinutes:e.target.checked?60:null})}/> Repeat unresolved reminders</label>
        {draft.cooldownMinutes!==null && <Input type="number" label="Repeat interval (minutes)"
          required min={5} max={1440} step={1} value={Number.isNaN(draft.cooldownMinutes)?'':draft.cooldownMinutes}
          onChange={e=>setDraft({...draft,cooldownMinutes:e.currentTarget.valueAsNumber})}/>}
        <p className="text-xs text-[var(--pos-text-muted)]">Running out always triggers an alert. If available stock gets lower, the next check can alert before the repeat interval.</p>
        <Button type="submit" size="sm">Save alert schedule</Button>
      </fieldset>
    </form>}
    <div className="flex gap-2">
      <Button type="button" size="sm" variant="outline" disabled={busy}
        onClick={()=>void operate(path,undefined,true)}>Reload alerts and settings</Button>
      <Button type="button" size="sm" variant="outline" disabled={busy||!snapshot?.settings.enabled}
        onClick={()=>void operate(path+'/check',{method:'POST'})}>Check now</Button>
    </div>
    {snapshot?.truncated && <p role="status">This scan was limited to the 100 lowest available quantities. See Inventory for the remaining shortages.</p>}
    {snapshot && <div className="space-y-2">
      <h4 className="font-semibold">Recent off-hours events</h4>
      {!snapshot.events.length && <p>No off-hours events recorded.</p>}
      <ul className="max-h-64 space-y-2 overflow-auto">
        {snapshot.events.map(event=><li key={event.id} className="space-y-1 rounded-lg border p-2">
          <strong>{event.label}</strong>
          <div className="text-xs">Recorded available: {event.available} {event.unit} · {event.trigger==='weekend'?'Weekend':'Outside weekday hours'} · {stamp.format(new Date(event.recordedAt))}</div>
          {event.acknowledgedAt ? <p className="text-xs">Acknowledged</p> :
            <Button type="button" size="sm" variant="outline" disabled={busy} aria-label={'Acknowledge off-hours alert for '+event.label}
              onClick={()=>void operate(path+'/'+encodeURIComponent(event.id)+'/acknowledge',{method:'POST'})}>Acknowledge</Button>}
        </li>)}
      </ul>
      <p className="text-xs">Historical readings only. Acknowledging an event does not change stock or place an order.</p>
    </div>}
  </section>;
}
