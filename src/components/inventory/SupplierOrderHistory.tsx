import React, { useEffect, useState } from 'react';
import { useApp } from '../../context/AppContext.tsx';
import { apiRequest } from '../../services/apiClient.ts';
import { escapeHtml } from '../../shared/printDocument.ts';
import { downloadPrintDocument, openPrintPreview } from '../../services/printService.ts';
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
  const { notify } = useApp();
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
  function openDocument(order: Order, download: boolean) {
    const recordedAt = new Date(order.recordedAt).toLocaleString();
    const rows = order.lines.map(line =>
      `<tr><td>${escapeHtml(line.name)}</td><td>${line.quantity}</td><td>${escapeHtml(line.unit)}</td></tr>`
    ).join('');
    const markup = `<h1>Placed supplier order</h1>
      <p>Supplier: ${escapeHtml(order.supplier)}<br>Reference: ${escapeHtml(order.reference)}<br>Recorded: ${escapeHtml(recordedAt)}</p>
      <table style="width:100%;text-align:left"><thead><tr><th>Material</th><th>Ordered quantity</th><th>Unit</th></tr></thead><tbody>${rows}</tbody></table>`;
    try {
      const output = download ? downloadPrintDocument : openPrintPreview;
      output('Supplier-order-' + order.reference, markup, 'A4', 0);
    } catch (reason) {
      notify(reason instanceof Error ? reason.message : 'Unable to open the order document.', 'error');
    }
  }
  return <Modal open onClose={onClose} title="Supplier order history" maxWidth="lg">
    {error && <p role="alert">{error} <Button onClick={() => setAttempt(n => n + 1)}>Retry</Button></p>}
    {!page && !error && <p>Loading orders…</p>}
    {page?.orders.length === 0 && <p>No placed orders recorded.</p>}
    {page?.orders.map(order => <details key={order.sequence} className="py-2 border-b">
      <summary>{order.supplier} · {order.reference} · {new Date(order.recordedAt).toLocaleDateString()}</summary>
      <ul>{order.lines.map((line, index) => <li key={index}>{line.name} · {line.quantity} {line.unit}</li>)}</ul>
      <div className="flex flex-wrap gap-2 py-2">
        <Button size="sm" variant="outline" onClick={() => openDocument(order, false)}>Print order</Button>
        <Button size="sm" variant="outline" onClick={() => openDocument(order, true)}>Download order</Button>
      </div>
    </details>)}
    <div className="flex gap-2 mt-3">
      {pages.length > 0 && <Button onClick={() => setPages(prev => prev.slice(0, -1))}>Newer orders</Button>}
      {page?.next != null && <Button onClick={() => setPages([...pages, page.next!])}>Older orders</Button>}
    </div>
  </Modal>;
}
