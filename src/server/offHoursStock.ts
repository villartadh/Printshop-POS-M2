import { randomUUID } from 'node:crypto';
import { Router } from 'express';
import { db } from './db.ts';
import { requireAuth, requireRole } from './auth.ts';
import { DEFAULT_OFF_HOURS, offHoursWindow, parseOffHoursSettings, shouldRepeatOffHoursAlert,
  type OffHoursSettings, type OffHoursEvent, type OffHoursSnapshot } from '../shared/offHoursStock.ts';

const key = 'off_hours_stock';
const SCAN_LIMIT = 100;
const HISTORY_LIMIT = 200;
const number = "ROUND(MAX(0,i.quantity_on_hand-MAX(0,i.reserved_quantity)),2)";
function read(): OffHoursSnapshot {
  const row = db.prepare('SELECT value_json FROM app_settings WHERE key=?').get(key) as {value_json:string} | undefined;
  if (!row) return {settings:DEFAULT_OFF_HOURS,events:[],truncated:false};
  const snapshot:OffHoursSnapshot=JSON.parse(row.value_json);
  return {...snapshot,settings:parseOffHoursSettings(snapshot.settings) ?? DEFAULT_OFF_HOURS};
}
function save(snapshot: OffHoursSnapshot, stamp: string) {
  db.prepare(`INSERT INTO app_settings(key,value_json,updated_at) VALUES(?,?,?)
    ON CONFLICT(key) DO UPDATE SET value_json=excluded.value_json,updated_at=excluded.updated_at`)
    .run(key, JSON.stringify(snapshot), stamp);
}
function collect(snapshot: OffHoursSnapshot, now: Date): OffHoursSnapshot {
  const trigger = offHoursWindow(snapshot.settings,now);
  if (!trigger) return snapshot;
  const rows = db.prepare(`
      SELECT i.id AS itemId,e.epoch,i.name AS label,i.unit,${number} AS available,i.minimum_threshold AS threshold
      FROM inventory_items i JOIN inventory_alert_epochs e ON e.item_id=i.id
      WHERE i.is_demo=0 AND i.archived_at IS NULL
        AND (${number}<=0 OR (i.minimum_threshold>0 AND
          (${number}<i.minimum_threshold OR (?=1 AND ${number}=i.minimum_threshold))))
      ORDER BY available,i.id LIMIT ?`)
    .all(snapshot.settings.triggerMode === 'at_or_below_minimum' ? 1 : 0, SCAN_LIMIT+1) as Pick<OffHoursEvent,'itemId'|'epoch'|'label'|'unit'|'available'|'threshold'>[];
  const current = rows.slice(0,SCAN_LIMIT);
  const retained = new Map([...snapshot.events].reverse().map(e => [e.epoch,e]));
  const additions: OffHoursEvent[] = [];
  for (const row of current) {
    const last = retained.get(row.epoch);
    // A worsening shortage is immediate. Repeats for non-worsening stock are opt-in.
    if (last && !shouldRepeatOffHoursAlert(last,row.available,snapshot.settings.cooldownMinutes,now)) continue;
    additions.push({ ...row, id:randomUUID(),trigger,recordedAt:now.toISOString(),acknowledgedAt:null });
  }
  const truncated = rows.length > SCAN_LIMIT;
  if (!additions.length && truncated===snapshot.truncated) return snapshot;
  // Retain the latest event for every evaluated shortage before filling remaining history slots.
  const active = new Set(current.map(r=>r.epoch));
  const priority = new Set<string>();
  const recent = [...additions,...snapshot.events];
  const newestActive = recent.filter(e=>{
    if (!active.has(e.epoch)||priority.has(e.epoch)) return false;
    priority.add(e.epoch); return true;
  });
  const ids = new Set(newestActive.map(e=>e.id));
  const keep = new Set([...newestActive,...recent.filter(e=>!ids.has(e.id)).slice(0,HISTORY_LIMIT-newestActive.length)].map(e=>e.id));
  return {...snapshot,events:recent.filter(e=>keep.has(e.id)),truncated};
}

// Scheduled calls use the server clock, not a client-provided timestamp.
export function scanOffHoursStock(now = new Date()): OffHoursSnapshot {
  const current=read();
  if (!offHoursWindow(current.settings,now)) return current;
  return db.transaction(()=>{
    const snapshot=read();
    const next=collect(snapshot,now);
    if(next!==snapshot) save(next,now.toISOString());
    return next;
  }).immediate();
}
export function startOffHoursStockMonitor(): () => void {
  const run=()=>{
    try { scanOffHoursStock(); }
    catch { console.error('Off-hours stock check failed; the monitor will retry.'); }
  };
  run();
  const timer=setInterval(run,60_000);
  timer.unref();
  return ()=>clearInterval(timer);
}
export const offHoursStockRouter = Router();
offHoursStockRouter.use(requireAuth,requireRole(['admin','manager']));
offHoursStockRouter.get('/',(_req,res)=>res.json(read()));
offHoursStockRouter.put('/',(req,res)=>{
  const incoming=parseOffHoursSettings(req.body);
  if(!incoming) return res.status(400).json({error:'Choose valid hours, a watch period and a threshold rule. Repeat reminders must be off or 5–1440 minutes.'});
  const now=new Date();
  const next=db.transaction(()=>{
    const snapshot=read();
    if (snapshot.settings.revision!==incoming.revision) return null;
    const settings:OffHoursSettings={...incoming,revision:randomUUID()};
    const updated=collect({...snapshot,settings},now);
    save(updated,now.toISOString()); return updated;
  }).immediate();
  if(!next) return res.status(409).json({error:'Alert settings changed. Reload before updating.'});
  return res.json(next);
});
offHoursStockRouter.post('/check',(_req,res)=>res.json(scanOffHoursStock()));
offHoursStockRouter.post('/:id/acknowledge',(req,res)=>{
  const id=String(req.params.id);
  const next=db.transaction(()=>{
    const snapshot=read();
    const match=snapshot.events.find(e=>e.id===id);
    if(!match) return null;
    if(match.acknowledgedAt) return snapshot;
    const now=new Date().toISOString();
    const updated={...snapshot,events:snapshot.events.map(e=>e.id===id?{...e,acknowledgedAt:now}:e)};
    save(updated,now); return updated;
  }).immediate();
  if(!next) return res.status(404).json({error:'This alert is no longer in retained history.'});
  return res.json(next);
});
