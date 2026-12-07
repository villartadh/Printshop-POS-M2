import test from 'node:test';
import assert from 'node:assert/strict';
import { deliveryStatus, validDeliveryDate } from '../src/shared/supplierDelivery.ts';
test('accepts real date-only dates and rejects calendar rollover and timestamp inputs', () => {
  for (const valid of ['2024-02-29','2026-12-01']) assert.equal(validDeliveryDate(valid),true);
  for (const bad of ['2026-02-29','2026-04-31','2026-4-01','2026-01-01T00:00:00Z',null]) assert.equal(validDeliveryDate(bad),false);
});
test('counts completed deliveries against expected dates, never against catalog lead times', () => {
  assert.equal(deliveryStatus(null,null),'Untracked');
  assert.equal(deliveryStatus('2026-01-01',null),'Awaiting delivery');
  assert.equal(deliveryStatus('2026-01-01','2026-01-01'),'On time');
  assert.equal(deliveryStatus('2026-01-01','2025-12-31'),'On time');
  assert.equal(deliveryStatus('2026-01-01','2026-01-02'),'Late');
});
