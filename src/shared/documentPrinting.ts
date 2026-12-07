import type { InventoryItem, PrintService, ServiceAttributeGroup, ServiceConfigSelection } from './types.ts';

export const PAPER_SIZES = ['Short', 'A4', 'Long', 'A3'] as const;
export const PRINT_MODES = [{ id: 'bw', label: 'Black & White' }, { id: 'color', label: 'Colored' }] as const;
export type PaperSize = typeof PAPER_SIZES[number];
export type PrintMode = typeof PRINT_MODES[number]['id'];
export type DocumentPaper = { inventoryItemId: string; rates: Partial<Record<PrintMode, number>> };
export type DocumentRow = DocumentPaper & { size: PaperSize };

export function isSheetUnit(unit: string) {
  return /^(sheet|sheets)$/i.test(unit.trim());
}

type PaperMaterial = Pick<InventoryItem, 'id'|'name'|'category'|'unit'|'archivedAt'|'itemType'>;
export function isPaperMaterial(item: PaperMaterial, size: PaperSize) {
  if (item.archivedAt || item.itemType !== 'consumable' || !isSheetUnit(item.unit)) return false;
  const name = item.name.toLowerCase();
  if (!/\bbond\s*paper\b/.test(name) && !(/\bbond\b/.test(name) && /\bpaper\b/i.test(item.category))) return false;
  const token = (s: string) => new RegExp('\\b' + s.toLowerCase() + '\\b').test(name);
  // Do not silently treat Legal as Long, or ambiguous labels such as A4/Short as a size.
  return !token('legal') && PAPER_SIZES.filter(token).length === 1 && token(size);
}

export function makeDocumentGroups(rows: DocumentRow[]): ServiceAttributeGroup[] {
  const sizes = PAPER_SIZES.flatMap(size => {
    const row = rows.find(row => row.size === size);
    return row ? [{ id: size, label: size, priceDelta: 0, documentPaper: {
      inventoryItemId: row.inventoryItemId, rates: row.rates,
    } }] : [];
  });
  const modes = PRINT_MODES.filter(mode => sizes.some(paper => paper.documentPaper.rates[mode.id] !== undefined))
    .map(mode => ({ ...mode, priceDelta: 0 }));
  return [
    {key:'paperSize', label:'Paper Size', options:sizes, defaultOptionId:sizes[0]?.id ?? ''},
    {key:'colorMode', label:'Print Mode', options:modes, defaultOptionId:modes[0]?.id ?? ''},
  ];
}

export function hasDocumentPricing(service: Pick<PrintService,'attributeGroups'>) {
  return Array.isArray(service.attributeGroups) && service.attributeGroups.some(g =>
    Array.isArray(g?.options) && g.options.some(o => o && Object.hasOwn(o, 'documentPaper')));
}

export function documentRows(service: Pick<PrintService,'attributeGroups'>): DocumentRow[] {
  return (service.attributeGroups.find(g => g.key === 'paperSize')?.options ?? [])
    .flatMap(o => o.documentPaper && PAPER_SIZES.includes(o.id as PaperSize) ? [{size:o.id as PaperSize,...o.documentPaper}] : []);
}

export function resolveDocumentPrint(service: PrintService, config: ServiceConfigSelection) {
  const row = documentRows(service).find(row => row.size === config.selectedAttributes.paperSize);
  const mode = PRINT_MODES.find(o => o.id === config.selectedAttributes.colorMode);
  const rate = row && mode ? row.rates[mode.id] : undefined;
  return row && mode && typeof rate === 'number' && Number.isFinite(rate) && rate > 0
    ? {row, mode, rate} : undefined;
}

export function validateDocumentPricing(service: Partial<PrintService>, lookup: (id: string) => PaperMaterial|undefined) {
  if (!hasDocumentPricing({attributeGroups:service.attributeGroups ?? []})) return;
  const groups = service.attributeGroups!;
  const sizes = groups[0]?.options;
  const modes = groups[1]?.options;
  if (service.pricingMethod !== 'per_page' || service.unitLabel !== 'page' ||
      service.requiresConfiguration !== true || service.allowPagesAndCopies !== true ||
      service.allowCustomDimensions !== false || service.bulkTiers?.length ||
      groups.length !== 2 || groups[0].key !== 'paperSize' || groups[1].key !== 'colorMode' ||
      !Array.isArray(sizes) || !sizes.length || sizes.length > PAPER_SIZES.length || !Array.isArray(modes)) {
    return 'Document pricing requires a single-sided per-page service with pages and copies.';
  }
  const usedSizes = new Set<string>();
  const usedMaterials = new Set<string>();
  const usedModes = new Set<string>();
  for (const option of sizes) {
    if (!option || !PAPER_SIZES.includes(option.id as PaperSize) || usedSizes.has(option.id) ||
        option.label !== option.id || option.priceDelta !== 0 || option.priceMultiplier !== undefined) return 'Invalid document paper size.';
    const paper = option.documentPaper;
    if (!paper || typeof paper.inventoryItemId !== 'string' || usedMaterials.has(paper.inventoryItemId) ||
        service.consumables?.some(b => b.inventoryItemId === paper.inventoryItemId)) return 'Link each paper once, outside extra consumables.';
    const item = lookup(paper.inventoryItemId);
    if (!item || !isPaperMaterial(item, option.id as PaperSize)) return 'Choose active bond paper for this size, stocked in sheets.';
    if (!paper.rates || typeof paper.rates !== 'object' || Array.isArray(paper.rates) || !Object.keys(paper.rates).length) return 'Set at least one print price for each linked size.';
    for (const [mode, rate] of Object.entries(paper.rates)) {
      if (!PRINT_MODES.some(o=>o.id===mode) || typeof rate !== 'number' || !Number.isFinite(rate) ||
          rate < 0.01 || rate > 1e6 || Math.abs(rate * 100 - Math.round(rate * 100)) > 1e-6) {
        return 'Enter a positive price per page with up to two decimal places.';
      }
      usedModes.add(mode);
    }
    usedSizes.add(option.id);
    usedMaterials.add(paper.inventoryItemId);
  }
  if (!usedSizes.has(groups[0].defaultOptionId) || modes.length !== usedModes.size ||
      new Set(modes.map(o=>o?.id)).size !== usedModes.size || !usedModes.has(groups[1].defaultOptionId) ||
      modes.some(o=>!o||!usedModes.has(o.id)||o.label!==PRINT_MODES.find(m=>m.id===o.id)?.label||
        o.priceDelta!==0||o.priceMultiplier!==undefined||Object.hasOwn(o,'documentPaper'))) return 'Invalid document print mode.';
}
