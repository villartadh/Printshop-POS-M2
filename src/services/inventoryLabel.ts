import QRCode from 'qrcode';
import { materialsForReceivingCode } from '../shared/inventoryReceivingCode.ts';
import { escapeHtml } from '../shared/printDocument.ts';
import type { InventoryItem } from '../types/inventory.ts';
import { openPrintPreview } from './printService.ts';

export function previewInventoryLabel(item: InventoryItem, items: InventoryItem[]) {
  const code = [item.barcode, item.sku].find(value => {
    if (!value) return false;
    const matches = materialsForReceivingCode(items, value);
    return matches.length === 1 && matches[0].id === item.id;
  });
  if (!code) throw new Error('Assign a unique barcode or SKU before printing this material label.');

  const { modules } = QRCode.create(code, { errorCorrectionLevel: 'M' });
  const size = modules.size + 8; // Leave a four-module quiet zone around the symbol.
  const squares: string[] = [];
  for (let row = 0; row < modules.size; row++) {
    for (let column = 0; column < modules.size; column++) {
      if (modules.get(row, column)) squares.push(`M${column + 4} ${row + 4}h1v1h-1z`);
    }
  }
  const symbol = `<svg role="img" aria-label="Receiving QR code" width="32mm" height="32mm" viewBox="0 0 ${size} ${size}" shape-rendering="crispEdges"><rect width="${size}" height="${size}" fill="white"/><path fill="black" d="${squares.join('')}"/></svg>`;
  const markup = `<section class="text-center" style="break-inside:avoid"><strong>${escapeHtml(item.name)}</strong><div>${symbol}</div><div>${escapeHtml(code)}</div><div>SKU: ${escapeHtml(item.sku)} · ${escapeHtml(item.unit)}</div>${item.storageLocation ? `<div>${escapeHtml(item.storageLocation)}</div>` : ''}</section>`;
  openPrintPreview(item.sku, markup, '58mm', 58);
}
