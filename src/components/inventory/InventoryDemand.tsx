import React, { useEffect, useState } from 'react';
import { apiRequest } from '../../services/apiClient.ts';
import { DataTable } from '../ui/DataTable.tsx';

interface DemandRow {
  id: string;
  name: string;
  unit: string;
  used: number;
  available: number;
  suggestedOrder: number | null;
  threshold: number;
  leadDays: number;
  runwayDays: number | null;
}

interface DemandSnapshot { rows: DemandRow[]; truncated: boolean }

export function InventoryDemand({ online }: { online: boolean }) {
  const [state, setState] = useState<DemandSnapshot | 'error' | null>(null);
  const [reload, setReload] = useState(0);
  useEffect(() => {
    let current = true;
    setState(null);
    if (online) apiRequest<DemandSnapshot>('/api/inventory/demand')
      .then(data => { if (current) setState(data); })
      .catch(() => { if (current) setState('error'); });
    return () => { current = false; };
  }, [online,reload]);

  return <section aria-label="Inventory demand" className="space-y-3">
    <div className="flex flex-wrap items-start justify-between gap-2">
      <div>
        <h2 className="text-sm font-semibold">Material demand · Last 30 days</h2>
        <p className="text-xs text-[var(--pos-text-muted)]">Suggestions combine available stock and supplier lead time with a forecast weighted 60% toward the last 7 days and 40% toward recorded usage over the active period (up to 30 days). A forecast needs two separate usage days. Without a usable forecast, low-stock suggestions use the configured order quantity or twice the threshold minus available stock, whichever is greater.</p>
      </div>
      <button type="button" className="text-xs underline" disabled={!online} onClick={() => { setState(null); setReload(n => n + 1); }}>Refresh demand</button>
    </div>
    {!online ? <p role="status">Connect to load recorded material demand.</p>
      : state === 'error' ? <p role="alert">Demand could not be loaded. Select Refresh demand to try again.</p>
      : state === null ? <p role="status">Loading material demand…</p>
      : <>
        {state.truncated && <p className="text-xs">Showing the first 100 materials, with suggested orders first.</p>}
        <DataTable rows={state.rows} rowKey={row => row.id} emptyTitle="No recent usage or materials at a configured reorder threshold" columns={[
          {key:'name',label:'Material',render:row => row.name},
          {key:'used',label:'Used in 30 days',render:row => `${row.used} ${row.unit}`},
          {key:'available',label:'Available now',render:row => `${row.available} ${row.unit}`},
          {key:'order',label:'Suggested reorder',render:row => row.suggestedOrder === null ? 'Not enough history' : row.suggestedOrder === 0 ? 'No order due' : <><strong>{row.suggestedOrder} {row.unit}</strong><div className="text-xs">{row.runwayDays === null ? 'Threshold only' : `Usage forecast · ${row.leadDays}d lead`} · threshold {row.threshold}</div></>},
          {key:'runway',label:'Estimated stock runway',render:row => row.runwayDays === null ? 'Not enough history' : `${row.runwayDays} days`},
        ]}/>
      </>}
  </section>;
}
