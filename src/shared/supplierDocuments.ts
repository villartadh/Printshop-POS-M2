export const SUPPLIER_FILE_MAX_BYTES = 1_048_576;
export const SUPPLIER_FILE_TYPES = ['quotation','invoice','agreement','other'] as const;
export type SupplierFileType = typeof SUPPLIER_FILE_TYPES[number];
export interface SupplierFile {
  id: string;
  name: string;
  kind: SupplierFileType;
  size: number;
  createdAt: string;
}

export function supplierFileFormat(name: string, bytes: Uint8Array): string | null {
  if (!name || name.length > 120 || name !== name.trim() || /[<>:"/\\|?*\p{Cc}\p{Cf}]/u.test(name)) return null;
  if (bytes.length < 8 || bytes.length > SUPPLIER_FILE_MAX_BYTES) return null;
  const file = name.toLowerCase();
  const starts = (magic: number[]) => magic.every((n,i)=>bytes[i]===n);
  if (file.endsWith('.pdf') && starts([37,80,68,70,45])) return 'application/pdf';
  if (file.endsWith('.png') && starts([137,80,78,71,13,10,26,10])) return 'image/png';
  if (/\.jpe?g$/.test(file) && starts([255,216,255])) return 'image/jpeg';
  return null;
}
