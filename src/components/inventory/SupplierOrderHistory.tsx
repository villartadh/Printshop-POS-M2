import React, { useEffect, useState } from 'react';
import { useApp } from '../../context/AppContext.tsx';
import { apiRequest } from '../../services/apiClient.ts';
import { deliveryStatus, type SupplierDeliveryScore } from '../../shared/supplierDelivery.ts';
import { validSupplierOrderQuote, type SupplierOrderQuote } from '../../shared/procurement.ts';
import { escapeHtml } from '../../shared/printDocument.ts';
import { downloadPrintDocument, openPrintPreview } from '../../services/printService.ts';
import { Button } from '../ui/Primitives.tsx';
import { Modal } from '../ui/Overlays.tsx';

interface Order {
  sequence: number;
  supplier: string;
  reference: string;
  recordedAt: string;
  expectedDelivery: string | null;
  actualDelivery: string | null;
  deliveryRevision: number;
  lines: { name: string; quantity: number; unit: string; quote?:SupplierOrderQuote }[];
}

function quoteLabel(value:unknown) {
  if (!validSupplierOrderQuote(value)) return 'Not recorded';
  return value.currency+' '+(value.unitMinor/100).toFixed(2);
}

function DeliveryForm({ order, onSaved }: { order: Order; onSaved: () => void }) {
  const [expected, setExpected] = useState(order.expectedDelivery ?? '');
  const [actual, setActual] = useState(order.actualDelivery ?? '');
  const [saving, setSaving] = useState(false);
  const pending = React.useRef(false);
  const [error, setError] = useState('');
  async function save(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (pending.current) return;
    pending.current = true;
    setSaving(true); setError('');
    try {
      await apiRequest('/api/supplier-orders/' + order.sequence + '/delivery', {
        method: 'PUT', body: JSON.stringify({ expected, actual: actual || null, revision: order.deliveryRevision }),
      });
      onSaved();
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : 'Unable to save delivery dates.');
    } finally { pending.current = false; setSaving(false); }
  }
  return <form aria-label={'Delivery dates for ' + order.reference} className="space-y-2 py-2" onSubmit={save}>
    <p>Delivery status: {deliveryStatus(order.expectedDelivery,order.actualDelivery)}</p>
    <p className="text-sm">Record dates only. This does not receive or deduct stock.</p>
    <div className="flex flex-wrap gap-3">
      <label className="flex flex-col">Promised delivery date
        <input type="date" required value={expected} disabled={saving} onChange={e=>setExpected(e.target.value)} />
      </label>
      <label className="flex flex-col">Actual delivery date
        <input type="date" value={actual} required={Boolean(order.actualDelivery)} disabled={saving} onChange={e=>setActual(e.target.value)} />
      </label>
    </div>
    {error && <p role="alert">{error}</p>}
    <Button size="sm" type="submit" disabled={saving}>Save delivery dates</Button>
  </form>;
}

export function SupplierOrderHistory({ onClose }: { onClose: () => void }) {
  const { notify } = useApp();
  const [pages, setPages] = useState<number[]>([]);
  const [page, setPage] = useState<{ orders: Order[]; next: number | null } | null>(null);
  const [error, setError] = useState('');
  const [attempt, setAttempt] = useState(0);
  const [performance, setPerformance] = useState<SupplierDeliveryScore[]>([]);
  useEffect(() => {
    let current = true;
    setPage(null); setPerformance([]);
    setError('');
    const cursor = pages.at(-1);
    Promise.all([
      apiRequest<{ orders: Order[]; next: number | null }>('/api/supplier-orders' + (cursor ? '?before=' + cursor : '')),
      apiRequest<{ suppliers: SupplierDeliveryScore[] }>('/api/supplier-orders/delivery-performance'),
    ]).then(([value, metrics]) => { if (current) { setPage(value); setPerformance(metrics.suppliers); } })
      .catch(reason => { if (current) setError(reason instanceof Error ? reason.message : 'Unable to load orders.'); });
    return () => { current = false; };
  }, [pages, attempt]);
  function openDocument(order: Order, download: boolean) {
    const recordedAt = new Date(order.recordedAt).toLocaleString();
    const rows = order.lines.map(line =>
      `<tr><td>${escapeHtml(line.name)}</td><td>${line.quantity}</td><td>${escapeHtml(line.unit)}</td><td>${escapeHtml(quoteLabel(line.quote))}</td></tr>`
    ).join('');
    const markup = `<h1>Placed supplier order</h1>
      <p>Supplier: ${escapeHtml(order.supplier)}<br>Reference: ${escapeHtml(order.reference)}<br>Recorded: ${escapeHtml(recordedAt)}</p>
      <table style="width:100%;text-align:left"><thead><tr><th>Material</th><th>Ordered quantity</th><th>Unit</th><th>Quoted unit price</th></tr></thead><tbody>${rows}</tbody></table>`;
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
    {page && <section aria-label="Supplier delivery performance" className="pb-2">
      <h3 className="font-semibold">Supplier performance scorecard</h3>
      <p className="text-sm">Up to 25 suppliers across order history, ranked by completed deliveries with both dates. Overdue uses the Manila date.</p>
      {performance.length === 0 ? <p>No supplier orders recorded.</p> :
        <div className="overflow-x-auto"><table className="w-full text-sm">
          <thead><tr className="text-left">
            <th scope="col">Supplier</th><th scope="col">Orders</th><th scope="col">On time</th>
            <th scope="col">Late</th><th scope="col">Awaiting</th><th scope="col">Overdue</th>
            <th scope="col">No promised date</th><th scope="col">Avg. days late</th>
          </tr></thead>
          <tbody>{performance.map(row=><tr key={row.supplier} className="border-b">
            <th scope="row" className="py-2 text-left font-medium">{row.supplier}</th>
            <td>{row.orders}</td>
            <td>{row.tracked ? `${row.onTime} of ${row.tracked} (${Math.round(100 * row.onTime / row.tracked)}%)` : 'Not measured'}</td>
            <td>{row.tracked-row.onTime}</td><td>{row.awaiting}</td><td>{row.overdue}</td>
            <td>{row.orders-row.tracked-row.awaiting}</td>
            <td>{row.avgLateDays===null ? 'Not measured' : row.avgLateDays}</td>
          </tr>)}</tbody>
        </table></div>}
    </section>}
    {page?.orders.length === 0 && <p>No placed orders recorded.</p>}
    {page?.orders.map(order => <details key={order.sequence} className="py-2 border-b">
      <summary>{order.supplier} · {order.reference} · {new Date(order.recordedAt).toLocaleDateString()}</summary>
      <ul>{order.lines.map((line, index) => <li key={index}>{line.name} · {line.quantity} {line.unit}{line.quote && <> · Quoted: {quoteLabel(line.quote)}/unit</>}</li>)}</ul>
      <DeliveryForm key={order.deliveryRevision} order={order} onSaved={() => setAttempt(n=>n+1)} />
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
