import QRCode from 'qrcode';
import { loyaltyCardCode } from '../shared/loyaltyCard.ts';
import { escapeHtml } from '../shared/printDocument.ts';
import { downloadPrintDocument, openPrintPreview } from './printService.ts';

export const loyaltyCardThemes = {
  clean: {label:'Print-Saver White', paper:'#FFFFFF', ink:'#0F172A', border:'#94A3B8'},
  teal: {label:'Brand Teal', paper:'#0B3445', ink:'#FFFFFF', border:'#0D9488'},
  slate: {label:'Executive Dark', paper:'#0F172A', ink:'#F8FAFC', border:'#475569'},
} as const;
export type LoyaltyCardTheme = keyof typeof loyaltyCardThemes;
export const loyaltyCardCopyCounts = [1,2,4,8] as const;

export function loyaltyCardMarkup(customerId: string, customerName: string, businessName: string,
  theme: LoyaltyCardTheme = 'clean', copies = 1, includeBack = false) {
  const palette = Object.hasOwn(loyaltyCardThemes,theme) ? loyaltyCardThemes[theme] : loyaltyCardThemes.clean;
  const count = loyaltyCardCopyCounts.find(n=>n===copies) ?? 1;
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
  const card = `<section aria-label="Loyalty member card" style="width:85.6mm;height:54mm;border:1px solid ${palette.border};background:${palette.paper};color:${palette.ink};print-color-adjust:exact;-webkit-print-color-adjust:exact;padding:3mm;display:grid;grid-template-columns:minmax(0,1fr) 29mm;align-items:center;gap:2mm;break-inside:avoid"><div><strong>${escapeHtml(businessName || 'Printshop POS')}</strong><div>Loyalty member card</div><p style="max-height:24mm;overflow:hidden">${escapeHtml(customerName)}</p><small>Customer lookup only</small></div>${svg}</section>`;
  if (includeBack) {
    const back = `<section aria-label="Loyalty card back" style="width:85.6mm;height:54mm;border:1px dashed #64748B;background:white;color:#0F172A;padding:5mm;overflow:hidden"><strong>Member guide</strong><p>Show the QR on the front before paying. Ask the cashier to confirm the correct customer.</p><p>Ask in store about earning and redeeming loyalty points.</p><small>This card is for customer lookup only. It is not proof of payment.</small></section>`;
    const pair = `<div style="display:flex;flex-wrap:wrap;gap:4mm;margin-bottom:4mm;break-inside:avoid;page-break-inside:avoid">${card}${back}</div>`;
    return `<p>Print at actual size on A4. Cut out the matching front and back side by side. No duplex printing needed.</p>${pair.repeat(count)}`;
  }
  return `<div style="display:grid;grid-template-columns:repeat(auto-fit,85.6mm);gap:4mm;justify-content:start">${card.repeat(count)}</div>`;
}

export function previewLoyaltyCard(customerId: string, customerName: string, businessName: string) {
  openPrintPreview('Loyalty member card', loyaltyCardMarkup(customerId,customerName,businessName), 'A4', 190);
}

export function printLoyaltyCardSheet(customerId: string, customerName: string, businessName: string,
  theme: LoyaltyCardTheme, copies: number, output: 'preview'|'download', includeBack = false) {
  const markup=loyaltyCardMarkup(customerId,customerName,businessName,theme,copies,includeBack);
  if (output==='download') downloadPrintDocument('Loyalty card sheet',markup,'A4',190);
  else openPrintPreview('Loyalty card sheet',markup,'A4',190);
}
