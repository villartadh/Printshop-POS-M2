import React, { useEffect, useState } from 'react';
import { apiRequest } from '../../services/apiClient.ts';
import { Button } from '../ui/Primitives.tsx';
import { Modal } from '../ui/Overlays.tsx';

interface Order {
  sequence: number;
  supplier: string;
  reference: string;
  recordedAt: string;
  lines: { name: string; quantity: number; unit: string }[];
}

export function SupplierOrderHistory({ onClose }: { onClose: () => void }) {
  const [pages, setPages] = useState<number[]>([]);
  const [page, setPage] = useState<{ orders: Order[]; next: number | null } | null>(null);
  const [error, setError] = useState('');
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    let current = true;
    setPage(null);
    setError('');
    const cursor = pages.at(-1);
    apiRequest<{ orders: Order[]; next: number | null }>('/api/supplier-orders' + (cursor ? '?before=' + cursor : ''))
      .then(value => { if (current) setPage(value); })
      .catch(reason => { if (current) setError(reason instanceof Error ? reason.message : 'Unable to load orders.'); });
    return () => { current = false; };
  }, [pages, attempt]);
  return <Modal open onClose={onClose} title="Supplier order history" maxWidth="lg">
    {error && <p role="alert">{error} <Button onClick={() => setAttempt(n => n + 1)}>Retry</Button></p>}
    {!page && !error && <p>Loading orders…</p>}
    {page?.orders.length === 0 && <p>No placed orders recorded.</p>}
    {page?.orders.map(order => <details key={order.sequence} className="py-2 border-b">
      <summary>{order.supplier} · {order.reference} · {new Date(order.recordedAt).toLocaleDateString()}</summary>
      <ul>{order.lines.map((line, index) => <li key={index}>{line.name} · {line.quantity} {line.unit}</li>)}</ul>
    </details>)}
    <div className="flex gap-2 mt-3">
      {pages.length > 0 && <Button onClick={() => setPages(prev => prev.slice(0, -1))}>Newer orders</Button>}
      {page?.next != null && <Button onClick={() => setPages([...pages, page.next!])}>Older orders</Button>}
    </div>
  </Modal>;
}
