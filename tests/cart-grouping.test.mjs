import test from 'node:test';
import assert from 'node:assert/strict';
import { DEFAULT_SETTINGS, DEMO_SERVICES } from '../src/shared/defaults.ts';
import { addIdenticalCartService } from '../src/shared/cartGrouping.ts';
import { calculateCartItemTotals, calculateOrderTotals, calculateServicePrice, getDefaultServiceSelection } from '../src/shared/pricingEngine.ts';
import { verifyCatalogPricing } from '../src/shared/authoritativePricing.ts';

const tax = DEFAULT_SETTINGS.taxAndCurrency;
const document = {...DEMO_SERVICES[0], basePrice:2, pricingMethod:'per_page', allowPagesAndCopies:true,
  requiresProductionJob:false, bulkTiers:[], defaultDesignFee:0, attributeGroups:[],
  consumables:[{inventoryItemId:'paper',quantityPerUnit:1},{inventoryItemId:'ink',quantityPerUnit:0.25}]};
function line(service=document, patch={}, id='first') {
  const config={...getDefaultServiceSelection(service),...patch};
  const p=calculateServicePrice(service,config,tax);
  const item={id,serviceId:service.id,sku:service.sku,serviceName:service.name,pricingMethod:service.pricingMethod,
    unitLabel:service.unitLabel,config,unitPrice:p.unitPrice,effectiveQuantity:p.effectiveQuantity,
    lineSubtotal:p.lineSubtotal,costTotal:p.estimatedCost,displaySummary:p.displaySummary,requiresProductionJob:service.requiresProductionJob,
    consumables:service.consumables,discountType:'none',discountValue:0};
  return {...item,...calculateCartItemTotals(item,tax)};
}
const combine=(a,b,s=document)=>addIdenticalCartService([a],b,s,tax);

test('two matching page jobs become one line, with both copies and original total',()=>{
  const item=line(), added=line(document,{},'second');
  const cart=combine(item,added);
  assert.equal(cart.length,1);
  assert.equal(cart[0].id,'first');
  assert.equal(cart[0].config.copies,2);
  assert.equal(cart[0].effectiveQuantity,2);
  assert.equal(cart[0].lineTotal,4);
  assert.deepEqual(cart[0].consumables,item.consumables);
  assert.equal(item.config.copies,1);
  assert.deepEqual(calculateOrderTotals(cart,'none',0,tax),calculateOrderTotals([item,added],'none',0,tax));
  assert.equal(verifyCatalogPricing({items:cart,orderDiscountType:'none',orderDiscountValue:0,
    ...calculateOrderTotals(cart,'none',0,tax),payments:[]},id=>id===document.id?document:undefined,DEFAULT_SETTINGS,'cashier').totalAmount,4);
});

test('repeated additions accumulate, and fixed-price service uses quantity',()=>{
  const service={...document,pricingMethod:'fixed'};
  const item=line(service);
  const cart=addIdenticalCartService(combine(item,item,service),item,service,tax);
  assert.equal(cart[0].config.quantity,3);
  assert.equal(cart[0].lineTotal,6);
});

test('different page counts, dimensions, instructions, options or rush are separate',()=>{
  for (const patch of [{pages:2},{width:2},{notes:'separate finishing'},{selectedAttributes:{paper:'a3'}},{isRush:true}]) {
    assert.equal(combine(line(),line(document,patch)).length,2);
  }
  const a=line(document,{selectedAttributes:{paper:'a4',color:'bw'}});
  const b=line(document,{selectedAttributes:{color:'bw',paper:'a4'}});
  assert.equal(combine(a,b).length,1);
});

test('different material recipes, discounts, production jobs or per-line fees stay separate',()=>{
  assert.equal(combine(line(),{...line(),consumables:[{inventoryItemId:'other',quantityPerUnit:1}]}).length,2);
  assert.equal(combine({...line(),discountType:'fixed',discountValue:1},line()).length,2);
  const production={...document,requiresProductionJob:true};
  assert.equal(combine(line(production),line(production),production).length,2);
  const fee=line(document,{designFee:1});
  assert.equal(combine(fee,fee).length,2);
});

test('merging never silently changes tier pricing or rounded stock consumption',()=>{
  const bulk={...document,bulkTiers:[{minQty:2,unitPrice:1.5}]};
  assert.equal(combine(line(bulk),line(bulk),bulk).length,2);
  const small={...document,consumables:[{inventoryItemId:'ink',quantityPerUnit:0.015}]};
  assert.equal(combine(line(small),line(small),small).length,2);
});
