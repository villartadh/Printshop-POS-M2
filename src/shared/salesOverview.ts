import type { Transaction } from './types.ts';

type ReportSale = Pick<Transaction, 'type' | 'createdAt' | 'paymentStatus' | 'totalAmount' | 'amountPaid' | 'balanceDue'>;
type SalesDay = { date: string; count: number; billedCents: number };
const PHILIPPINE_DAY = new Intl.DateTimeFormat('en-CA', {
  timeZone: 'Asia/Manila', year: 'numeric', month: '2-digit', day: '2-digit',
});

export function summarizeSalesOverview(sales: readonly ReportSale[]) {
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
  const days = [...byDay.values()].sort((a, b) => b.date.localeCompare(a.date)).slice(0, 14);
  return { count, billedCents, paidCents, balanceCents, days, dayCount: byDay.size,
    maxDailyCents: Math.max(0, ...days.map(day => day.billedCents)) };
}
