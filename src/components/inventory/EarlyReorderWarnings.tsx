import React, { useEffect, useState } from 'react';
import { apiRequest } from '../../services/apiClient.ts';
import { Button } from '../ui/Primitives.tsx';

interface EarlyReorderSnapshot {
  truncated: boolean;
  rows: { id: string; name: string; unit: string; available: number; threshold: number;
    leadDays: number; runwayDays: number; suggestedOrder: number }[];
}

export function EarlyReorderWarnings({ online }: { online: boolean }) {
  // Remount on reconnection so an old estimate is never shown as fresh.
  return <section aria-label="Early reorder warnings" className="space-y-2 border-t pt-3">
    <h3 className="font-semibold">Early reorder warnings</h3>
    <p className="text-xs text-[var(--pos-text-muted)]">These materials are above their current stock thresholds, but recorded usage suggests they could reach those thresholds before a supplier delivery. Forecast only; no order is placed.</p>
    {online ? <WarningResults /> : <p role="status">Reconnect to check early reorder warnings.</p>}
  </section>;
}

function WarningResults() {
  const [snapshot, setSnapshot] = useState<EarlyReorderSnapshot | 'error' | null>(null);
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    let current = true;
    apiRequest<EarlyReorderSnapshot>('/api/inventory/demand?view=early-reorder')
      .then(value => { if (current) setSnapshot(value); })
      .catch(() => { if (current) setSnapshot('error'); });
    return () => { current = false; };
  }, [attempt]);

  return <>
    <Button size="sm" variant="outline" disabled={snapshot === null} onClick={() => {
      setSnapshot(null);
      setAttempt(value => value + 1);
    }}>Refresh forecast</Button>
    {snapshot === null ? <p role="status">Checking recorded usage…</p>
      : snapshot === 'error' ? <p role="alert">Forecast unavailable. Select Refresh forecast to try again.</p>
      : snapshot.rows.length === 0 ? <p>No early warnings from recorded usage. Items without enough history are not assessed.</p>
      : <>
        {snapshot.truncated && <p className="text-xs">Showing the first 100 early warnings, shortest estimated stock runway first.</p>}
        <ul className="space-y-2">{snapshot.rows.map(row =>
          <li key={row.id} className="rounded-lg border border-[var(--pos-border)] p-2">
            <strong>{row.name}</strong>
            <div className="text-xs">Available: {row.available} {row.unit} · Threshold: {row.threshold} {row.unit} · Supplier lead: {row.leadDays} days</div>
            <div className="text-xs">Estimated stock runway: {row.runwayDays} days · Suggested order: {row.suggestedOrder} {row.unit}</div>
          </li>
        )}</ul>
      </>}
  </>;
}
