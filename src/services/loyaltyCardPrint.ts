import QRCode from 'qrcode';
import { loyaltyCardCode } from '../shared/loyaltyCard.ts';
import { escapeHtml } from '../shared/printDocument.ts';
import { openPrintPreview } from './printService.ts';

export function previewLoyaltyCard(customerId: string, customerName: string, businessName: string) {
  const code = loyaltyCardCode(customerId);
  const { modules } = QRCode.create(code, { errorCorrectionLevel: 'M' });
  const size = modules.size + 8;
  const dots: string[] = [];
  for (let row = 0; row < modules.size; row++) {
    for (let column = 0; column < modules.size; column++) {
      if (modules.get(row, column)) dots.push(`M${column + 4} ${row + 4}h1v1h-1z`);
    }
  }
  const svg = `<svg role="img" aria-label="Loyalty card QR code" width="29mm" height="29mm" viewBox="0 0 ${size} ${size}" shape-rendering="crispEdges"><rect width="${size}" height="${size}" fill="white"/><path fill="black" d="${dots.join('')}"/></svg>`;
  const card = `<section aria-label="Loyalty member card" style="width:85.6mm;height:54mm;border:1px solid black;padding:3mm;display:grid;grid-template-columns:minmax(0,1fr) 29mm;align-items:center;gap:2mm;break-inside:avoid"><div><strong>${escapeHtml(businessName || 'Printshop POS')}</strong><div>Loyalty member card</div><p style="max-height:24mm;overflow:hidden">${escapeHtml(customerName)}</p><small>Customer lookup only</small></div>${svg}</section>`;
  openPrintPreview('Loyalty member card', card, 'A4', 190);
}
