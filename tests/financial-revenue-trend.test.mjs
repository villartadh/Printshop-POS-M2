import test from 'node:test';
import assert from 'node:assert/strict';
import { summarizeRevenueTrend } from '../src/shared/salesOverview.ts';

const sale=(date,amount,paymentStatus='paid')=>({type:'sale',createdAt:date,totalAmount:amount,amountPaid:amount,balanceDue:0,paymentStatus});
test('caps the trend to 30 days and compares equal halves, including no-sale days',()=>{
  const data=[sale('2026-11-01T15:59:59Z',900),sale('2026-11-01T16:00:00Z',30),sale('2026-11-16T16:00:00Z',60),sale('2026-12-01T16:00:00Z',700),sale('2026-11-30T01:00:00Z',100,'refunded')];
  const r=summarizeRevenueTrend(data,'2026-11-01','2026-12-01');
  assert.equal(r.days.length,30);
  assert.deepEqual(r.days[0],{date:'2026-11-02',count:1,billedCents:3000});
  assert.deepEqual(r.days.at(-1),{date:'2026-12-01',count:0,billedCents:0});
  assert.equal(r.revenueCents,9000);
  assert.equal(r.averageCents,300);
  assert.equal(r.activeDays,2);
  assert.equal(r.peak.date,'2026-11-17');
  assert.equal(r.growthPercent,100);
});

test('respects shorter selected periods and omits comparison without sufficient evidence',()=>{
  const r=summarizeRevenueTrend([sale('2026-11-30T16:00:00Z',12.34)],'2026-12-01','2026-12-02');
  assert.equal(r.days.length,2);
  assert.equal(r.averageCents,617);
  assert.equal(r.growthPercent,null);
  assert.equal(summarizeRevenueTrend([],'2026-12-01','2026-12-30').peak,null);
  assert.equal(summarizeRevenueTrend([],'2026-12-03','2026-12-02'),null);
});
