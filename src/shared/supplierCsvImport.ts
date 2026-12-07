export const SUPPLIER_CSV_MAX_BYTES = 64_000;
export const SUPPLIER_CSV_MAX_ROWS = 100;
export const SUPPLIER_CSV_TEMPLATE = 'sku,supplier,supplier_contact,supplier_sku,lead_time_days\r\n';
const fields = ['sku', 'supplier', 'supplier_contact', 'supplier_sku', 'lead_time_days'] as const;

export type SupplierCsvRow = {
  line: number;
  sku: string;
  supplier: string;
  supplierContact?: string;
  supplierSku?: string;
  leadTimeDays?: number;
};

export function parseSupplierCsv(source: string): SupplierCsvRow[] {
  if (new TextEncoder().encode(source).length > SUPPLIER_CSV_MAX_BYTES) throw new Error('Supplier CSV must be 64 KB or smaller.');
  const csv = source.replace(/^\uFEFF/u, '');
  const records: { line: number; values: string[] }[] = [];
  let row: string[] = [], value = '', state: 'field' | 'quoted' | 'closed' = 'field';
  let line = 1, start = 1;
  function field() { row.push(value.trim()); value = ''; state = 'field'; }
  function record() {
    field();
    if (row.some(Boolean)) records.push({ line: start, values: row });
    row = [];
    if (records.length > SUPPLIER_CSV_MAX_ROWS + 1) throw new Error('Import at most 100 supplier rows at a time.');
  }
  for (let i = 0; i < csv.length; i++) {
    const ch = csv[i];
    if (state === 'quoted') {
      if (ch === '"' && csv[i + 1] === '"') { value += '"'; i++; }
      else if (ch === '"') state = 'closed';
      else {
        value += ch;
        if (ch === '\n' || (ch === '\r' && csv[i + 1] !== '\n')) line++;
      }
    } else if (ch === ',') field();
    else if (ch === '\n' || ch === '\r') {
      record();
      if (ch === '\r' && csv[i + 1] === '\n') i++;
      start = ++line;
    } else if (ch === '"' && state === 'field' && !value) state = 'quoted';
    else if (ch === '"' || state === 'closed') throw new Error(`Line ${line}: invalid CSV quoting.`);
    else value += ch;
  }
  if (state === 'quoted') throw new Error(`Line ${start}: CSV quote is not closed.`);
  record();
  const headers = (records.shift()?.values ?? []).map(header => header.toLowerCase());
  if (!headers.includes('sku') || !headers.includes('supplier') ||
      headers.some(header => !fields.some(field => field === header)) || new Set(headers).size !== headers.length) {
    throw new Error('Use the supplier CSV template with unique sku and supplier headers. Pricing and stock columns are not accepted.');
  }
  if (!records.length) throw new Error('The CSV has no supplier rows.');
  const seen = new Set<string>();
  return records.map(({ line, values }) => {
    if (values.length !== headers.length) throw new Error(`Line ${line}: the number of columns does not match the header.`);
    const get = (key: typeof fields[number]) => values[headers.indexOf(key)] ?? '';
    const sku = get('sku'), supplier = get('supplier'), supplierContact = get('supplier_contact'), supplierSku = get('supplier_sku');
    const lead = get('lead_time_days');
    if (!sku || !supplier || [sku, supplier, supplierContact, supplierSku].some(v => v.length > 160 || /[\u0000-\u001f\u007f]/u.test(v))) {
      throw new Error(`Line ${line}: enter a SKU and supplier, with no control characters and up to 160 characters per field.`);
    }
    if (seen.has(sku.toLowerCase())) throw new Error(`Line ${line}: each inventory SKU may appear only once.`);
    seen.add(sku.toLowerCase());
    if (lead && (!/^\d{1,4}$/u.test(lead) || Number(lead) > 3650)) throw new Error(`Line ${line}: lead time must be a whole number from 0 to 3650 days.`);
    return { line, sku, supplier, ...(supplierContact && { supplierContact }), ...(supplierSku && { supplierSku }),
      ...(lead && { leadTimeDays: Number(lead) }) };
  });
}

export const SUPPLIER_CSV_URL = '/api/supplier-csv';
export type SupplierCsvValues = { supplier: string; supplierContact: string; supplierSku: string; leadTimeDays: number };
export type SupplierCsvChange = {
  id: string;
  sku: string;
  material: string;
  before: SupplierCsvValues;
  after: SupplierCsvValues;
};
export type SupplierCsvPreview = { revision: string; changes: SupplierCsvChange[] };
