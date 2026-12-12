import express from 'express';
import { db, writeAuditLog } from './db.ts';
import { validDeliveryDate, type SupplierDeliveryScore } from '../shared/supplierDelivery.ts';
import type { AuthenticatedRequest } from './auth.ts';
import { validOrderQuantity, validSupplierOrderQuote, type SupplierOrderQuote } from '../shared/procurement.ts';

export const supplierOrders = express.Router();

supplierOrders.get('/', (req, res) => {
  const before = req.query.before;
  if (before !== undefined && (typeof before !== 'string' || !/^[1-9]\d*$/.test(before) || !Number.isSafeInteger(Number(before))))
    return res.status(400).json({ error: 'Invalid order history page.' });
  const rows = db.prepare(`SELECT sequence, supplier, reference, recorded_at, lines_json, expected_delivery_date, actual_delivery_date, delivery_revision FROM supplier_orders
    WHERE sequence < ? ORDER BY sequence DESC LIMIT 26`).all(Number(before ?? Number.MAX_SAFE_INTEGER)) as
    { sequence: number; supplier: string; reference: string; recorded_at: string; lines_json: string; expected_delivery_date: string | null; actual_delivery_date: string | null; delivery_revision: number }[];
  const orders = rows.slice(0, 25).map(row => ({ sequence: row.sequence, supplier: row.supplier,
    reference: row.reference, recordedAt: row.recorded_at, lines: JSON.parse(row.lines_json), expectedDelivery: row.expected_delivery_date, actualDelivery: row.actual_delivery_date, deliveryRevision: row.delivery_revision }));
  res.setHeader('Cache-Control', 'no-store');
  res.json({ orders, next: rows.length > 25 ? orders[24].sequence : null });
});

supplierOrders.put('/:sequence/delivery', (req: AuthenticatedRequest, res) => {
  const sequence = Number(req.params.sequence);
  const { expected, actual, revision } = req.body ?? {};
  const today = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Manila' }).format(new Date());
  if (!/^[1-9]\d*$/.test(String(req.params.sequence)) || !Number.isSafeInteger(sequence) ||
      !Number.isSafeInteger(revision) || revision < 0 || !validDeliveryDate(expected) ||
      (actual !== null && (!validDeliveryDate(actual) || actual > today))) {
    return res.status(400).json({ error: 'Enter a valid promised date and, if delivered, an actual date no later than today.' });
  }
  const result = db.transaction(() => {
    const row = db.prepare('SELECT expected_delivery_date, actual_delivery_date, delivery_revision FROM supplier_orders WHERE sequence=?')
      .get(sequence) as { expected_delivery_date: string | null; actual_delivery_date: string | null; delivery_revision: number } | undefined;
    if (!row) return { status: 404, error: 'Supplier order not found.' };
    if (row.expected_delivery_date === expected && row.actual_delivery_date === actual) return { status: 200 };
    if (row.delivery_revision !== revision) return { status: 409, error: 'Delivery dates changed. Reload the order before making another edit.' };
    if (row.actual_delivery_date !== null && actual === null) return { status: 400, error: 'Enter the corrected actual date; a recorded delivery cannot be cleared here.' };
    db.prepare('UPDATE supplier_orders SET expected_delivery_date=?,actual_delivery_date=?,delivery_revision=delivery_revision+1 WHERE sequence=?')
      .run(expected,actual,sequence);
    writeAuditLog(req.authUser!.id,req.authUser!.fullName,'SUPPLIER_DELIVERY_UPDATED','supplier_order',String(sequence),'Recorded or corrected supplier delivery dates.');
    return { status: 200 };
  }).immediate();
  res.setHeader('Cache-Control', 'no-store');
  return res.status(result.status).json(result.error ? { error: result.error } : { recorded: true });
});

supplierOrders.get('/delivery-performance', (_req,res) => {
  // Use recorded purchase orders, not current inventory costs or display names.
  const today = new Intl.DateTimeFormat('sv-SE',{timeZone:'Asia/Manila'}).format(new Date());
  const suppliers = db.prepare(`SELECT MIN(supplier) AS supplier,
      COUNT(*) AS orders,
      SUM(CASE WHEN expected_delivery_date IS NOT NULL AND actual_delivery_date IS NOT NULL THEN 1 ELSE 0 END) AS tracked,
      SUM(CASE WHEN actual_delivery_date <= expected_delivery_date THEN 1 ELSE 0 END) AS onTime,
      SUM(CASE WHEN expected_delivery_date IS NOT NULL AND actual_delivery_date IS NULL THEN 1 ELSE 0 END) AS awaiting,
      SUM(CASE WHEN expected_delivery_date < ? AND actual_delivery_date IS NULL THEN 1 ELSE 0 END) AS overdue,
      ROUND(AVG(CASE WHEN actual_delivery_date > expected_delivery_date
           THEN julianday(actual_delivery_date)-julianday(expected_delivery_date) END),1) AS avgLateDays
    FROM supplier_orders
    GROUP BY supplier_key ORDER BY tracked DESC, supplier_key LIMIT 25`).all(today) as SupplierDeliveryScore[];
  res.setHeader('Cache-Control', 'no-store');
  res.json({ suppliers });
});

supplierOrders.post('/', (req: AuthenticatedRequest, res) => {
  const { supplier, reference, lines } = req.body ?? {};
  if (typeof supplier !== 'string' || !supplier.trim() || typeof reference !== 'string' ||
      !reference.trim() || reference.trim().length > 100 || !Array.isArray(lines) || !lines.length || lines.length > 1000)
    return res.status(400).json({ error: 'Enter a supplier reference and 1–1000 order lines.' });
  const requested: { id: string; quantity: number; quote?:SupplierOrderQuote }[] = [];
  const ids = new Set<string>();
  for (const line of lines) {
    if (!line || typeof line.id !== 'string' || !line.id || ids.has(line.id) ||
        !validOrderQuantity(line.quantity) || line.quantity <= 0 ||
        (line.quote !== undefined && !validSupplierOrderQuote(line.quote)))
      return res.status(400).json({ error: 'Invalid or duplicate material, quantity or quoted price in order.' });
    ids.add(line.id);
    requested.push({id:line.id,quantity:line.quantity,...(line.quote===undefined?{}:{quote:{currency:line.quote.currency,unitMinor:line.quote.unitMinor}})});
  }
  requested.sort((a, b) => a.id < b.id ? -1 : a.id > b.id ? 1 : 0);
  const supplierKey = supplier.trim().toLowerCase(), refKey = reference.trim().toLowerCase();
  const payload = JSON.stringify(requested);
  const result = db.transaction(() => {
    const prior = db.prepare('SELECT request_json FROM supplier_orders WHERE supplier_key=? AND reference_key=?')
      .get(supplierKey, refKey) as { request_json: string } | undefined;
    if (prior) return prior.request_json === payload ? { status: 200 } :
      { status: 409, error: 'This supplier reference already has different order lines.' };
    const find = db.prepare('SELECT name, unit, supplier FROM inventory_items WHERE id=? AND archived_at IS NULL');
    const snapshot = [];
    for (const line of requested) {
      const item = find.get(line.id) as { name: string; unit: string; supplier: string } | undefined;
      if (!item || item.supplier.trim().toLowerCase() !== supplierKey)
        return { status: 409, error: 'The material or its supplier changed. Refresh inventory.' };
      snapshot.push({ name: item.name, unit: item.unit, quantity: line.quantity, ...(line.quote===undefined?{}:{quote:line.quote}) });
    }
    db.prepare(`INSERT INTO supplier_orders(supplier_key,supplier,reference,reference_key,actor_id,recorded_at,request_json,lines_json)
      VALUES(?,?,?,?,?,?,?,?)`).run(supplierKey,supplier.trim(),reference.trim(),refKey,req.authUser!.id,
        new Date().toISOString(),payload,JSON.stringify(snapshot));
    return { status: 201 };
  }).immediate();
  res.status(result.status).json(result.error ? { error: result.error } : { recorded: true });
});
