import test from 'node:test';
import assert from 'node:assert/strict';
import { summarizeSalesOverview } from '../src/shared/salesOverview.ts';

const sale = (overrides={}) => ({ type:'sale', createdAt:'2026-12-05T15:59:59Z', paymentStatus:'paid', totalAmount:10.01, amountPaid:10.01, balanceDue:0, ...overrides });

test('uses Philippine sale date, cents and the recorded paid and balance amounts', () => {
  const overview = summarizeSalesOverview([
    sale(),
    sale({createdAt:'2026-12-05T16:00:00Z', paymentStatus:'partial', totalAmount:25.3, amountPaid:5.2, balanceDue:20.1}),
    sale({paymentStatus:'voided'}), sale({paymentStatus:'refunded'}), sale({type:'refund'}),
  ]);
  assert.deepEqual(overview, {count:2,billedCents:3531,paidCents:1521,balanceCents:2010,dayCount:2,maxDailyCents:2530,days:[
    {date:'2026-12-06',count:1,billedCents:2530},{date:'2026-12-05',count:1,billedCents:1001},
  ]});
});

test('chart shows only the latest 14 selling dates without truncating totals', () => {
  const overview = summarizeSalesOverview(Array.from({length:16}, (_,i)=>sale({createdAt:`2026-11-${String(i+1).padStart(2,'0')}T12:00:00Z`})));
  assert.equal(overview.count,16);
  assert.equal(overview.billedCents,16016);
  assert.equal(overview.dayCount,16);
  assert.equal(overview.days.length,14);
  assert.equal(overview.days[0].date,'2026-11-16');
  assert.equal(overview.days.at(-1).date,'2026-11-03');
  assert.deepEqual(summarizeSalesOverview([sale({createdAt:'invalid'})]).days,[]);
});
