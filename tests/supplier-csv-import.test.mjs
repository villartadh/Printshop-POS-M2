import assert from 'node:assert/strict';
import test from 'node:test';
import { parseSupplierCsv, SUPPLIER_CSV_TEMPLATE } from '../src/shared/supplierCsvImport.ts';

test('supplier CSV preserves leading zeros, quoted punctuation and explicit zero lead time', () => {
  assert.deepEqual(parseSupplierCsv('\uFEFF'+SUPPLIER_CSV_TEMPLATE+'0007,"Paper, ""Co.""",email@example.invalid,0042,0\r\nA03,Materials,,,\r\n'), [
    { line: 2, sku: '0007', supplier: 'Paper, "Co."', supplierContact: 'email@example.invalid', supplierSku: '0042', leadTimeDays: 0 },
    { line: 3, sku: 'A03', supplier: 'Materials' },
  ]);
});
test('supplier CSV rejects unsupported stock and cost fields, duplicate SKUs and malformed or oversized files', () => {
  assert.throws(() => parseSupplierCsv('sku,supplier,unit_cost\nX,Shop,10'), /template/);
  assert.throws(() => parseSupplierCsv('sku,supplier\nAA,Shop\naa,Else'), /only once/);
  assert.throws(() => parseSupplierCsv('sku,supplier\nAA,"unfinished'), /quote is not closed/);
  assert.throws(() => parseSupplierCsv('sku,supplier\nAA,"Shop"x'), /invalid CSV quoting/);
  assert.throws(() => parseSupplierCsv('sku,supplier\nAA,Shop,unexpected'), /number of columns/);
  assert.throws(() => parseSupplierCsv('sku,supplier\nAA,"new\nline"'), /control characters/);
  assert.throws(() => parseSupplierCsv('sku,supplier,lead_time_days\nAA,Shop,1.5'), /whole number/);
  assert.throws(() => parseSupplierCsv('sku,supplier\n'+Array.from({length:101},(_,i)=>`${i},Shop`).join('\n')), /100 supplier rows/);
  assert.throws(() => parseSupplierCsv('x'.repeat(64001)), /64 KB/);
});
