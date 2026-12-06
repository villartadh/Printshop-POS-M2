import test from 'node:test';
import assert from 'node:assert/strict';
import { DEFAULT_SETTINGS, DEMO_SERVICES } from '../src/shared/defaults.ts';
import { isPaperMaterial, makeDocumentGroups, resolveDocumentPrint, validateDocumentPricing } from '../src/shared/documentPrinting.ts';
import { calculateCartItemTotals, calculateServicePrice, getDefaultServiceSelection } from '../src/shared/pricingEngine.ts';
import { addIdenticalCartService } from '../src/shared/cartGrouping.ts';

const sheet={id:'short',name:'Short Bondpaper',unit:'sheet',category:'Paper',itemType:'consumable'};

test('real bond-paper sizes stay distinct and ambiguous names, reams and archived items are ignored',()=>{
  assert.equal(isPaperMaterial(sheet,'Short'),true);
  assert.equal(isPaperMaterial({...sheet,name:'Bond Paper A4 (80gsm)'},'A4'),true);
  for(const item of [sheet,{...sheet,name:'Long / A4 Bond Paper'},{...sheet,name:'Legal Bond Paper'},
      {...sheet,name:'A4 Bond Paper',unit:'ream'},{...sheet,name:'A4 Bond Paper',archivedAt:'archived'}]){
    assert.equal(isPaperMaterial(item,'A4'),false);
  }
});

test('only configured modes price a document and cart grouping preserves size, mode and paper',()=>{
  const s={...DEMO_SERVICES[0], pricingMethod:'per_page',unitLabel:'page',requiresConfiguration:true,
    allowCustomDimensions:false,allowPagesAndCopies:true, requiresProductionJob:false,defaultDesignFee:0,
    bulkTiers:[],consumables:[],attributeGroups:makeDocumentGroups([
      {size:'Short',inventoryItemId:'short',rates:{color:5}},
      {size:'A4',inventoryItemId:'a4',rates:{bw:5,color:5}},
    ])};
  assert.equal(validateDocumentPricing(s,id=>id==='short'?sheet:{...sheet,id:'a4',name:'A4 Bond Paper'}),undefined);
  const config=getDefaultServiceSelection(s);
  assert.deepEqual(config.selectedAttributes,{paperSize:'Short',colorMode:'color'});
  assert.equal(resolveDocumentPrint(s,{...config,selectedAttributes:{paperSize:'Short',colorMode:'bw'}}),undefined);
  const tax=DEFAULT_SETTINGS.taxAndCurrency;
  const line=(id,paperSize,colorMode)=>{
    const next={...config,selectedAttributes:{paperSize,colorMode}};
    const price=calculateServicePrice(s,next,tax);
    const item={id,serviceId:s.id,sku:s.sku,serviceName:s.name,pricingMethod:s.pricingMethod,
      unitLabel:s.unitLabel,config:next,...price,costTotal:price.estimatedCost,discountType:'none',discountValue:0};
    return {...item,...calculateCartItemTotals(item,tax)};
  };
  const first=line('first','A4','color');
  const rows=[line('second','A4','bw'),line('third','Short','color'),line('fourth','A4','color')]
    .reduce((cart,added)=>addIdenticalCartService(cart,added,s,tax),[first]);
  assert.equal(rows.length,3);
  assert.equal(rows[0].config.copies,2);
  assert.equal(rows[0].lineTotal,10);
  assert.deepEqual(rows.map(r=>r.consumables[0].inventoryItemId),['a4','a4','short']);
});
