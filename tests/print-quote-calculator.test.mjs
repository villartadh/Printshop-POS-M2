import test from 'node:test';
import assert from 'node:assert/strict';
import { calculateDynamicPrintQuote, resolveVolumeDiscountPercent } from '../src/shared/printQuoteCalculator.ts';
import { DEFAULT_SETTINGS } from '../src/shared/defaults.ts';

const tax=DEFAULT_SETTINGS.taxAndCurrency;
const banner={ width:3,height:2,dimensionUnit:'ft',paperTypeId:'tarpaulin_13oz',quantity:25,finishing:'eyelets_hem',isRush:true,designFee:50 };
test('banner estimate preserves area, finish, discount, rush and design policy',()=>{
  const q=calculateDynamicPrintQuote(banner,tax);
  assert.equal(q.areaSqFt,6);
  assert.equal(q.baseUnitPrice,174);
  assert.equal(q.volumeDiscountSavings,435);
  assert.equal(q.rushSurcharge,978.75);
  assert.equal(q.finalTotal,4943.75);
  const inches=calculateDynamicPrintQuote({...banner,width:36,height:24,dimensionUnit:'in'},tax);
  assert.equal(inches.finalTotal,q.finalTotal);
});

test('discount thresholds and supported double-sided print pricing',()=>{
  assert.deepEqual([24,25,99,100,249,250].map(resolveVolumeDiscountPercent),[0,10,10,18,18,25]);
  const opts={width:1,height:1,dimensionUnit:'ft',paperTypeId:'bond_80gsm',quantity:1};
  assert.equal(calculateDynamicPrintQuote({...opts,doubleSided:true},tax).finalTotal,9.63);
  assert.equal(calculateDynamicPrintQuote({...opts,dimensionUnit:'in'},tax).areaSqFt,.1);
});

test('invalid or unsupported estimates never substitute another material or size',()=>{
  for (const invalid of [{width:0},{height:Infinity},{width:101},{quantity:1.5},{quantity:100001},
    {quantity:0},{paperTypeId:'unknown'},{finishing:'unknown'},{dimensionUnit:'unknown'},{doubleSided:true},
    {designFee:-1},{designFee:0.001},{designFee:1e9}]) {
    assert.throws(()=>calculateDynamicPrintQuote({...banner,...invalid},tax),RangeError);
  }
});

test('quick quote uses the same half-up total area as measured checkout',()=>{
  const q=calculateDynamicPrintQuote({...banner,width:1.5,height:0.67,quantity:1},tax);
  assert.equal(q.totalAreaSqFt,1.01);
});
