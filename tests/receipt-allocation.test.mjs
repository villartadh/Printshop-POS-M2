import assert from 'node:assert/strict';
import test from 'node:test';
import {allocateReceiptNumber} from '../src/server/receiptAllocation.ts';

const date = new Date('2026-12-07T10:00:00.000Z');

test('automatic receipts retry occupied numbers and retain the order-type prefix', () => {
  for (const [type, prefix] of [['sale','OR'], ['quotation','QT'], ['held','HLD']]) {
    const issued = new Set([`${prefix}-261207-ABCDEF123456`]);
    const candidates = ['ABCDEF123456','FEEDBA123456'];
    const next = allocateReceiptNumber(type, undefined, number => issued.has(number), date, () => candidates.shift());
    assert.equal(next, `${prefix}-261207-FEEDBA123456`);
    assert.equal(candidates.length, 0);
  }
});

test('explicit receipts are never silently reassigned', () => {
  const generate = () => assert.fail('explicit numbers must not generate a replacement');
  assert.equal(allocateReceiptNumber('sale','Existing-Format',()=>false,date,generate),'Existing-Format');
  assert.throws(()=>allocateReceiptNumber('sale','Existing-Format',()=>true,date,generate),{statusCode:409,message:'Receipt number already exists.'});
});

test('persistent automatic collisions stop safely without returning a duplicate', () => {
  let attempts = 0;
  assert.throws(() => allocateReceiptNumber('sale', undefined, () => true, date, () => {
    attempts++;
    return 'ABCDEF123456';
  }), {statusCode:503});
  assert.equal(attempts, 8);
});
