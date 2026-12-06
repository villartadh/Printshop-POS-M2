import test from 'node:test';
import assert from 'node:assert/strict';
import { loyaltyCardCode, customerIdFromLoyaltyCard } from '../src/shared/loyaltyCard.ts';

test('card encodes only the exact customer identifier in a versioned lookup namespace', () => {
  const id = 'cust_1796540000000_0000a1bc';
  const code = loyaltyCardCode(id);
  assert.equal(code, 'PSPOS:LOYALTY:1:' + id);
  assert.equal(customerIdFromLoyaltyCard('  ' + code + '\r\n'), id);
  assert.notEqual(customerIdFromLoyaltyCard(loyaltyCardCode(id.toUpperCase())), id);
});

test('unsupported versions, raw barcodes, malformed IDs, and trailing fields do not match', () => {
  for (const code of ['cust-emma', '007001', 'PSPOS:LOYALTY:2:cust-emma', 'PSPOS:LOYALTY:1:',
    'PSPOS:LOYALTY:1:cust-emma:extra', 'PSPOS:LOYALTY:1:<name>', 'PSPOS:LOYALTY:1:' + 'a'.repeat(101)]) {
    assert.equal(customerIdFromLoyaltyCard(code), null);
  }
  assert.throws(() => loyaltyCardCode('invalid id'), /printable member code/);
});
