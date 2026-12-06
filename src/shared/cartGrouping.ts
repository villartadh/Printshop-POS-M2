import { calculateCartItemTotals, calculateServicePrice, roundAmount } from './pricingEngine.ts';
import type { CartItem, PrintService, TaxAndCurrencyConfig } from './types.ts';

export function usesCartCopies(service: PrintService): boolean {
  return service.allowPagesAndCopies && ['per_page', 'per_copy', 'per_sheet'].includes(service.pricingMethod);
}

function sameMap(left: Record<string, string>, right: Record<string, string>): boolean {
  return Object.keys(left).length === Object.keys(right).length &&
    Object.entries(left).every(([key, value]) => Object.hasOwn(right, key) && right[key] === value);
}

function sameBindings(left: CartItem, right: CartItem): boolean {
  return left.consumables.length === right.consumables.length &&
    left.consumables.every((binding, index) => binding.inventoryItemId === right.consumables[index].inventoryItemId &&
      binding.quantityPerUnit === right.consumables[index].quantityPerUnit);
}

export function addIdenticalCartService(
  cart: CartItem[], added: CartItem, service: PrintService, tax: TaxAndCurrencyConfig,
): CartItem[] {
  // Preserve separately tracked production jobs and individually entered custom lines.
  if (added.isCustomItem || added.requiresProductionJob) return [...cart, added];
  const count = usesCartCopies(service) ? 'copies' : 'quantity';
  const next = added.config;
  for (const [index, item] of cart.entries()) {
    if (item.isCustomItem || item.requiresProductionJob || item.serviceId !== added.serviceId ||
        item.sku !== added.sku || item.serviceName !== added.serviceName || item.pricingMethod !== added.pricingMethod ||
        item.unitLabel !== added.unitLabel || item.unitPrice !== added.unitPrice ||
        item.discountType !== 'none' || item.discountValue !== 0 || added.discountType !== 'none' ||
        added.discountValue !== 0 || !sameBindings(item, added)) continue;
    const current = item.config;
    if (current.pages !== next.pages || current.width !== next.width || current.height !== next.height ||
        current.dimensionUnit !== next.dimensionUnit || current.isRush !== next.isRush ||
        current.notes !== next.notes || !sameMap(current.selectedAttributes, next.selectedAttributes) ||
        // Charges entered per line cannot be collapsed into a single charge.
        current.designFee !== 0 || next.designFee !== 0 || current.laborFee !== 0 || next.laborFee !== 0 ||
        (count === 'copies' ? current.quantity !== next.quantity : current.copies !== next.copies)) continue;
    const combinedCount = current[count] + next[count];
    if (!Number.isSafeInteger(combinedCount) || current[count] < 1 || next[count] < 1) continue;
    const config = { ...current, [count]: combinedCount };
    const calc = calculateServicePrice(service, config, tax);
    const expectedQty = item.effectiveQuantity + added.effectiveQuantity;
    const deduction = (quantity: number, amount: number) => Math.round(Number((quantity * amount).toFixed(2)) * 100);
    if (Math.abs(calc.effectiveQuantity - expectedQty) > 1e-9 || calc.unitPrice !== item.unitPrice ||
        calc.lineSubtotal !== roundAmount(item.lineSubtotal + added.lineSubtotal, tax) ||
        calc.estimatedCost !== roundAmount(item.costTotal + added.costTotal, tax) ||
        item.consumables.some(({ quantityPerUnit }) =>
          deduction(calc.effectiveQuantity, quantityPerUnit) !== deduction(item.effectiveQuantity, quantityPerUnit) + deduction(added.effectiveQuantity, quantityPerUnit))) continue;
    const merged = { ...item, config, unitPrice: calc.unitPrice, effectiveQuantity: calc.effectiveQuantity,
      displaySummary: calc.displaySummary, lineSubtotal: calc.lineSubtotal, costTotal: calc.estimatedCost };
    const totals = calculateCartItemTotals(merged, tax);
    if (totals.lineTotal !== roundAmount(item.lineTotal + added.lineTotal, tax)) continue;
    return cart.map((line, lineIndex) => lineIndex === index ? { ...merged, ...totals } : line);
  }
  return [...cart, added];
}
