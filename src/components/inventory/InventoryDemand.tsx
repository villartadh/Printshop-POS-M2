import React, { useEffect, useState } from 'react';
import { apiRequest } from '../../services/apiClient.ts';
import { DataTable } from '../ui/DataTable.tsx';

interface DemandRow {
  id: string;
  name: string;
  unit: string;
  used: number;
  available: number;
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
        <p className="text-xs text-[var(--pos-text-muted)]">Recorded usage and waste only. Runway is an estimate based on available stock and at least two days of usage. No orders are placed.</p>
      </div>
      <button type="button" className="text-xs underline" disabled={!online} onClick={() => { setState(null); setReload(n => n + 1); }}>Refresh demand</button>
    </div>
    {!online ? <p role="status">Connect to load recorded material demand.</p>
      : state === 'error' ? <p role="alert">Demand could not be loaded. Select Refresh demand to try again.</p>
      : state === null ? <p role="status">Loading material demand…</p>
      : <>
        {state.truncated && <p className="text-xs">Showing the first 100 materials, with the shortest estimated runway first.</p>}
        <DataTable rows={state.rows} rowKey={row => row.id} emptyTitle="No recorded usage in the last 30 days" columns={[
          {key:'name',label:'Material',render:row => row.name},
          {key:'used',label:'Used in 30 days',render:row => `${row.used} ${row.unit}`},
          {key:'available',label:'Available now',render:row => `${row.available} ${row.unit}`},
          {key:'runway',label:'Estimated stock runway',render:row => row.runwayDays === null ? 'Not enough history' : `${row.runwayDays} days`},
        ]}/>
      </>}
  </section>;
}
