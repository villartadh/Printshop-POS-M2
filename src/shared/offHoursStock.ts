export interface OffHoursSettings {
  revision: string;
  enabled: boolean;
  opens: string;
  closes: string;
  weekdays: boolean;
  weekends: boolean;
  triggerMode: "below_minimum" | "at_or_below_minimum";
  cooldownMinutes: number | null;
}
export interface OffHoursEvent {
  id: string;
  itemId: string;
  epoch: string;
  label: string;
  unit: string;
  available: number;
  threshold: number;
  trigger: 'weekday' | 'weekend';
  recordedAt: string;
  acknowledgedAt: string | null;
}
export interface OffHoursSnapshot {
  settings: OffHoursSettings;
  events: OffHoursEvent[];
  truncated: boolean;
}
export const DEFAULT_OFF_HOURS: OffHoursSettings = {
  revision: '', enabled: false, opens: '08:00', closes: '18:00', weekdays: true, weekends: true,
  triggerMode: 'below_minimum', cooldownMinutes: null,
};
const clock = new Intl.DateTimeFormat('en-GB', {
  timeZone: 'Asia/Manila', weekday: 'short', hour: '2-digit', minute: '2-digit', hourCycle: 'h23',
});
const time = /^(?:[01][0-9]|2[0-3]):[0-5][0-9]$/;
export function parseOffHoursSettings(v: unknown): OffHoursSettings | undefined {
  if (!v || typeof v !== 'object') return;
  const {revision, enabled, opens, closes, weekdays, weekends,
    triggerMode = DEFAULT_OFF_HOURS.triggerMode, cooldownMinutes = DEFAULT_OFF_HOURS.cooldownMinutes
  } = v as Partial<OffHoursSettings>;
  if (typeof revision !== 'string' || (revision !== '' && !/^[a-f0-9-]{36}$/.test(revision))
    || typeof enabled !== 'boolean' || typeof weekdays !== 'boolean' || typeof weekends !== 'boolean'
    || (enabled && !weekdays && !weekends) || typeof opens !== 'string' || !time.test(opens)
    || typeof closes !== 'string' || !time.test(closes) || opens === closes) return;
  if (triggerMode !== 'below_minimum' && triggerMode !== 'at_or_below_minimum') return;
  if (cooldownMinutes !== null &&
      (!Number.isInteger(cooldownMinutes) || cooldownMinutes < 5 || cooldownMinutes > 1440)) return;
  return {revision, enabled, opens, closes, weekdays, weekends, triggerMode, cooldownMinutes};
}
export function shouldRepeatOffHoursAlert(last: Pick<OffHoursEvent,'available'|'recordedAt'>,
  available: number, cooldownMinutes: number | null, now: Date): boolean {
  if (available < last.available) return true;
  return cooldownMinutes !== null && now.getTime() - Date.parse(last.recordedAt) >= cooldownMinutes * 60_000;
}
export function offHoursWindow(settings: OffHoursSettings, now: Date): OffHoursEvent['trigger'] | null {
  if (!settings.enabled) return null;
  const local = Object.fromEntries(clock.formatToParts(now).map(p => [p.type, p.value]));
  if (local.weekday === 'Sat' || local.weekday === 'Sun') return settings.weekends ? 'weekend' : null;
  const hhmm = local.hour + ':' + local.minute;
  const open = settings.opens < settings.closes
    ? hhmm >= settings.opens && hhmm < settings.closes
    : hhmm >= settings.opens || hhmm < settings.closes;
  return settings.weekdays && !open ? 'weekday' : null;
}
