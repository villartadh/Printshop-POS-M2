import { randomUUID } from 'node:crypto';
import { Router } from 'express';
import { db } from './db.ts';
import { requireAuth, requireRole } from './auth.ts';
import { CHECKLIST_LIMIT, CHECKLIST_NAME_LIMIT, type EquipmentChecklist } from '../shared/equipmentChecklist.ts';

const key = 'equipment_checklist';
export function readEquipmentChecklist(): EquipmentChecklist {
  const row = db.prepare('SELECT value_json FROM app_settings WHERE key = ?').get(key) as { value_json: string } | undefined;
  return row ? JSON.parse(row.value_json) : { revision: '', entries: [] };
}

export const equipmentChecklistRouter = Router();
equipmentChecklistRouter.use(requireAuth, requireRole(['admin', 'manager']));
equipmentChecklistRouter.get('/', (_req, res) => {
  res.setHeader('Cache-Control', 'no-store');
  res.json(readEquipmentChecklist());
});
equipmentChecklistRouter.put('/', (req, res) => {
  const { revision, id, name, kind, ready, action } = req.body ?? {};
  const label = typeof name === 'string' ? name.trim() : '';
  if (typeof revision !== 'string' || revision.length > 36 ||
      (id !== undefined && (typeof id !== 'string' || !/^[a-f0-9-]{36}$/.test(id))) ||
      (action !== 'save' && action !== 'remove') ||
      (action === 'remove' ? !id : !label || label.length > CHECKLIST_NAME_LIMIT ||
        (kind !== 'equipment' && kind !== 'supply') || typeof ready !== 'boolean')) {
    return res.status(400).json({ error: 'Enter a valid checklist item and readiness status.' });
  }
  const result = db.transaction(() => {
    const current = readEquipmentChecklist();
    if (revision !== current.revision) return { status: 409, error: 'Checklist changed or this save already went through. Reload and review before trying again.' };
    if (id && !current.entries.some(entry => entry.id === id)) return { status: 404, error: 'Checklist item not found.' };
    if (!id && current.entries.length >= CHECKLIST_LIMIT) return { status: 400, error: 'The checklist is full (100 items).' };
    const entry = { id: id ?? randomUUID(), name: label, kind, ready };
    const next: EquipmentChecklist = {
      revision: randomUUID(),
      entries: action === 'remove' ? current.entries.filter(item => item.id !== id) :
        id ? current.entries.map(item => item.id === id ? entry : item) : [...current.entries, entry],
    };
    db.prepare(`INSERT INTO app_settings (key, value_json, updated_at) VALUES (?, ?, ?)
      ON CONFLICT(key) DO UPDATE SET value_json = excluded.value_json, updated_at = excluded.updated_at`)
      .run(key, JSON.stringify(next), new Date().toISOString());
    return { status: 200, next };
  }).immediate();
  if (!result.next) return res.status(result.status).json({ error: result.error });
  res.setHeader('Cache-Control', 'no-store');
  return res.json(result.next);
});
