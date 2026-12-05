import express from 'express';
import { db } from './db.ts';
import type { AuthenticatedRequest } from './auth.ts';
import { validOrderQuantity } from '../shared/procurement.ts';

export const supplierOrders = express.Router();

supplierOrders.get('/', (req, res) => {
  const before = req.query.before;
  if (before !== undefined && (typeof before !== 'string' || !/^[1-9]\d*$/.test(before) || !Number.isSafeInteger(Number(before))))
    return res.status(400).json({ error: 'Invalid order history page.' });
  const rows = db.prepare(`SELECT sequence, supplier, reference, recorded_at, lines_json FROM supplier_orders
    WHERE sequence < ? ORDER BY sequence DESC LIMIT 26`).all(Number(before ?? Number.MAX_SAFE_INTEGER)) as
    { sequence: number; supplier: string; reference: string; recorded_at: string; lines_json: string }[];
  const orders = rows.slice(0, 25).map(row => ({ sequence: row.sequence, supplier: row.supplier,
    reference: row.reference, recordedAt: row.recorded_at, lines: JSON.parse(row.lines_json) }));
  res.setHeader('Cache-Control', 'no-store');
  res.json({ orders, next: rows.length > 25 ? orders[24].sequence : null });
});

supplierOrders.post('/', (req: AuthenticatedRequest, res) => {
  const { supplier, reference, lines } = req.body ?? {};
  if (typeof supplier !== 'string' || !supplier.trim() || typeof reference !== 'string' ||
      !reference.trim() || reference.trim().length > 100 || !Array.isArray(lines) || !lines.length || lines.length > 1000)
    return res.status(400).json({ error: 'Enter a supplier reference and 1–1000 order lines.' });
  const requested: { id: string; quantity: number }[] = [];
  const ids = new Set<string>();
  for (const line of lines) {
    if (!line || typeof line.id !== 'string' || !line.id || ids.has(line.id) ||
        !validOrderQuantity(line.quantity) || line.quantity <= 0)
      return res.status(400).json({ error: 'Invalid or duplicate material in order.' });
    ids.add(line.id);
    requested.push({ id: line.id, quantity: line.quantity });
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
      snapshot.push({ name: item.name, unit: item.unit, quantity: line.quantity });
    }
    db.prepare(`INSERT INTO supplier_orders(supplier_key,supplier,reference,reference_key,actor_id,recorded_at,request_json,lines_json)
      VALUES(?,?,?,?,?,?,?,?)`).run(supplierKey,supplier.trim(),reference.trim(),refKey,req.authUser!.id,
        new Date().toISOString(),payload,JSON.stringify(snapshot));
    return { status: 201 };
  }).immediate();
  res.status(result.status).json(result.error ? { error: result.error } : { recorded: true });
});
