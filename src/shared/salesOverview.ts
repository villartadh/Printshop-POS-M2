import type { Transaction } from './types.ts';

type ReportSale = Pick<Transaction, 'type' | 'createdAt' | 'paymentStatus' | 'totalAmount' | 'amountPaid' | 'balanceDue'>;
type SalesDay = { date: string; count: number; billedCents: number };
const PHILIPPINE_DAY = new Intl.DateTimeFormat('en-CA', {
  timeZone: 'Asia/Manila', year: 'numeric', month: '2-digit', day: '2-digit',
});

export function summarizeSalesOverview(sales: readonly ReportSale[], chartLimit = 14) {
  const byDay = new Map<string, SalesDay>();
  let count = 0, billedCents = 0, paidCents = 0, balanceCents = 0;
  for (const sale of sales) {
    if (sale.type !== 'sale' || sale.paymentStatus === 'voided' || sale.paymentStatus === 'refunded') continue;
    const at = new Date(sale.createdAt);
    if (!Number.isFinite(at.valueOf())) continue;
    const date = PHILIPPINE_DAY.format(at);
    const billed = Math.round(sale.totalAmount * 100);
    const day = byDay.get(date) ?? { date, count: 0, billedCents: 0 };
    day.count++;
    day.billedCents += billed;
    byDay.set(date, day);
    count++;
    billedCents += billed;
    paidCents += Math.round(sale.amountPaid * 100);
    balanceCents += Math.round(sale.balanceDue * 100);
  }
  const days = [...byDay.values()].sort((a, b) => b.date.localeCompare(a.date)).slice(0, chartLimit);
  return { count, billedCents, paidCents, balanceCents, days, dayCount: byDay.size,
    maxDailyCents: days.reduce((max, day) => Math.max(max, day.billedCents), 0) };
}

const DAY_MS = 86_400_000;

export function summarizeRevenueTrend(sales: readonly ReportSale[], from: string, to: string) {
  const first = Date.parse(from + 'T00:00:00Z');
  const last = Date.parse(to + 'T00:00:00Z');
  if (!Number.isFinite(first) || !Number.isFinite(last) || first > last) return null;
  const start = Math.max(first, last - 29 * DAY_MS);
  const dates = Array.from({length: (last - start) / DAY_MS + 1}, (_, i) =>
    new Date(start + i * DAY_MS).toISOString().slice(0,10));
  const byDate = new Map(summarizeSalesOverview(sales, Infinity).days.map(day => [day.date, day]));
  const days = dates.map(date => byDate.get(date) ?? {date, count:0, billedCents:0});
  const revenueCents = days.reduce((sum, day)=>sum + day.billedCents, 0);
  const peak = days.reduce<SalesDay | null>((best, day)=>
    day.count > 0 && (!best || day.billedCents > best.billedCents) ? day : best, null);
  const previous = days.slice(0,15).reduce((sum, day)=>sum + day.billedCents, 0);
  const recent = days.slice(15).reduce((sum, day)=>sum + day.billedCents, 0);
  return {
    days, revenueCents, peak,
    averageCents: Math.round(revenueCents / days.length),
    activeDays: days.filter(day=>day.count > 0).length,
    growthPercent: days.length === 30 && previous > 0 ? Math.round((recent / previous - 1) * 1000) / 10 : null,
  };
}
