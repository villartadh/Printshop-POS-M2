import type { InventoryItem } from '../types/inventory.ts';

export function materialsForReceivingCode(items: InventoryItem[], code: string) {
  const value = code.trim();
  if (!value) return [];
  const sku = value.toLowerCase();
  return items.filter(item => !item.archivedAt &&
    (item.barcode === value || item.sku.toLowerCase() === sku));
}
