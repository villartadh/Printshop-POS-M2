import { createHash } from 'node:crypto';
import { Router } from 'express';
import { requireAuth, requireRole, type AuthenticatedRequest } from './auth.ts';
import { db, writeAuditLog } from './db.ts';
import { parseSupplierCsv, type SupplierCsvRow, type SupplierCsvChange } from '../shared/supplierCsvImport.ts';

type Material = {
  id: string; sku: string; name: string; supplier: string;
  supplier_contact: string; supplier_sku: string; lead_time_days: number;
};

function review(rows: SupplierCsvRow[]) {
  const lookup = db.prepare(`SELECT id,sku,name,supplier,supplier_contact,supplier_sku,lead_time_days
    FROM inventory_items WHERE sku = ? COLLATE NOCASE AND archived_at IS NULL LIMIT 2`);
  const all = rows.map((row): SupplierCsvChange => {
    const matches = lookup.all(row.sku) as Material[];
    if (matches.length !== 1) throw new ReviewError(`Line ${row.line}: SKU must match exactly one active inventory item.`);
    const match = matches[0];
    const before = { supplier: match.supplier, supplierContact: match.supplier_contact,
      supplierSku: match.supplier_sku, leadTimeDays: match.lead_time_days };
    const after = { supplier: row.supplier, supplierContact: row.supplierContact ?? before.supplierContact,
      supplierSku: row.supplierSku ?? before.supplierSku, leadTimeDays: row.leadTimeDays ?? before.leadTimeDays };
    return { id: match.id, sku: match.sku, material: match.name, before, after };
  });
  const revision = createHash('sha256').update(JSON.stringify(all)).digest('hex');
  return { revision, changes: all.filter(row => JSON.stringify(row.before) !== JSON.stringify(row.after)) };
}

class ReviewError extends Error {}

export const supplierCsvRouter = Router();
supplierCsvRouter.post('/', requireAuth, requireRole(['admin', 'manager']), (req: AuthenticatedRequest, res) => {
  const { csv, action, revision } = req.body ?? {};
  if (typeof csv !== 'string' || (action !== 'preview' && action !== 'apply') ||
      (action === 'apply' && (typeof revision !== 'string' || !/^[0-9a-f]{64}$/u.test(revision)))) {
    return res.status(400).json({ error: 'Review a supplier CSV before applying changes.' });
  }
  let rows: ReturnType<typeof parseSupplierCsv>;
  try { rows = parseSupplierCsv(csv); }
  catch (error) { return res.status(400).json({ error: (error as Error).message }); }
  res.setHeader('Cache-Control', 'no-store');
  try {
    if (action === 'preview') return res.json(db.transaction(() => review(rows))());
    const result = db.transaction(() => {
      const reviewed = review(rows);
      if (revision !== reviewed.revision) return null;
      const update = db.prepare(`UPDATE inventory_items SET supplier=?, supplier_contact=?, supplier_sku=?, lead_time_days=?, updated_at=? WHERE id=?`);
      const now = new Date().toISOString();
      for (const { id, after } of reviewed.changes) {
        update.run(after.supplier, after.supplierContact, after.supplierSku, after.leadTimeDays, now, id);
      }
      if (reviewed.changes.length) writeAuditLog(req.authUser!.id, req.authUser!.fullName, 'INVENTORY_SUPPLIER_CSV_IMPORTED',
        'inventory', 'supplier-csv', `Updated supplier details for ${reviewed.changes.length} inventory item(s)`);
      return { updated: reviewed.changes.length };
    }).immediate();
    if (!result) return res.status(409).json({ error: 'Inventory changed since the preview. Review the CSV again before importing.' });
    return res.json(result);
  } catch (error) {
    if (error instanceof ReviewError) return res.status(action === 'apply' ? 409 : 400).json({ error: error.message });
    throw error;
  }
});
