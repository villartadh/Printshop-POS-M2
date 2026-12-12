export function validDeliveryDate(value: unknown): value is string {
  if (typeof value !== 'string' || !/^20\d{2}-\d{2}-\d{2}$/.test(value)) return false;
  const date = new Date(value + 'T00:00:00Z');
  return Number.isFinite(date.getTime()) && date.toISOString().slice(0,10) === value;
}

export function deliveryStatus(expected: string | null, actual: string | null): 'Untracked' | 'Awaiting delivery' | 'On time' | 'Late' {
  if (!expected) return 'Untracked';
  if (!actual) return 'Awaiting delivery';
  return actual <= expected ? 'On time' : 'Late';
}

export interface SupplierDeliveryScore {
  supplier: string;
  orders: number;
  tracked: number;
  onTime: number;
  awaiting: number;
  overdue: number;
  avgLateDays: number | null;
}
