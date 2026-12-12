import { summarizeRevenueTrend, summarizeSalesOverview } from '../src/shared/salesOverview.ts';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {spawn} from 'node:child_process';
import {randomUUID} from 'node:crypto';
import net from 'node:net';
import { DatabaseSync } from 'node:sqlite';
import { snapshot } from './database-maintenance.mjs';
import {reviewSnapshot} from './ledger-review.mjs';
import {createHash} from 'node:crypto';
import { calculateServicePrice, calculateCartItemTotals, calculateOrderTotals } from '../src/shared/pricingEngine.ts';
import { makeDocumentGroups, PAPER_SIZES } from '../src/shared/documentPrinting.ts';
import { DEFAULT_SETTINGS } from '../src/shared/defaults.ts';
import { calculateDynamicPrintQuote } from '../src/shared/printQuoteCalculator.ts';
const root=path.resolve(path.dirname(fileURLToPath(import.meta.url)),'..');
export function acceptanceEnv(port, instance){return {...Object.fromEntries(Object.entries(process.env).filter(([k])=>/^(PATH|SYSTEMROOT|WINDIR|TEMP|TMP|HOME|USERPROFILE|APPDATA|LOCALAPPDATA)$/i.test(k))),NODE_ENV:'production',HOST:'127.0.0.1',PORT:String(port),LDC_INSTANCE:instance,SEED_DEMO:'false'};}
export function verifyResponse(result,status){assert.equal(result.status,status,`Expected HTTP ${status}, got ${result.status}`);return result.body;}
export function assertInstance(body,instance){assert.equal(body?.status,'ok');assert.equal(body?.instance,instance);}
export async function freePort(){const s=net.createServer();await new Promise((resolve,reject)=>{s.once('error',reject);s.listen(0,'127.0.0.1',resolve);});const port=s.address().port;await new Promise(resolve=>s.close(resolve));return port;}
async function main(){
 const report={version:JSON.parse(fs.readFileSync(path.join(root,'package.json'))).version,startedAt:new Date().toISOString(),status:'BLOCKED',checks:[]};
 const evidence=path.join(root,'.ldc');fs.mkdirSync(evidence,{recursive:true});
 let sandbox,child,exitPromise,spawnFailed=false;
 const check=async(name,fn)=>{try{await fn();report.checks.push({name,status:'PASS'});console.log('PASS',name);}catch(e){report.checks.push({name,status:'FAIL',error:String(e.message)});throw e;}};
 try{
  for(const p of ['node_modules/tsx/package.json','node_modules/better-sqlite3/package.json','dist/index.html'])if(!fs.existsSync(path.join(root,p)))throw new Error('Missing prerequisite: '+p+'; run install and build first.');
  sandbox=fs.mkdtempSync(path.join(os.tmpdir(),'printshop-pos-acceptance-'));fs.cpSync(path.join(root,'dist'),path.join(sandbox,'dist'),{recursive:true});
  const port=await freePort(), instance=randomUUID(), base=`http://127.0.0.1:${port}`;
  const password=randomUUID();let token,shift,customer,stock,ink,service,paid,partial,originalPaidRequest;
  const request=async(url,{method='GET',body,auth=false,headers={}}={})=>{const r=await fetch(base+url,{method,headers:{...(body!==undefined?{'Content-Type':'application/json'}:{}),...(auth?{Authorization:'Bearer '+token}:{}),...headers},body:body===undefined?undefined:JSON.stringify(body),signal:AbortSignal.timeout(5000)});const raw=await r.text();let data;try{data=JSON.parse(raw);}catch{data=raw;}return {status:r.status,body:data,headers:r.headers};};
  const start=async()=>{child=spawn(process.execPath,['--import',import.meta.resolve('tsx'),path.join(root,'scripts/start.ts')],{cwd:sandbox,env:acceptanceEnv(port,instance),stdio:'ignore'});spawnFailed=false;child.once('error',()=>{spawnFailed=true;});exitPromise=new Promise(resolve=>{child.once('exit',resolve);child.once('error',resolve);});for(let i=0;i<60;i++){if(spawnFailed||child.exitCode!==null||child.signalCode!==null)throw new Error('Isolated server exited during startup');try{assertInstance(verifyResponse(await request('/api/health'),200),instance);return;}catch{}await new Promise(r=>setTimeout(r,500));}throw new Error('Isolated server health timeout');};
  const stop=async()=>{if(!child)return;const p=child;if(p.exitCode===null&&p.signalCode===null&&!spawnFailed)p.kill();const timer=setTimeout(()=>p.kill('SIGKILL'),5000);try{await exitPromise;}finally{clearTimeout(timer);child=null;}};
  report.status='FAIL';
  await check('isolated production startup',start);
  await check('production HTML served',async()=>{const r=await request('/');assert.equal(r.status,200);assert.match(r.headers.get('content-type')||'',/text\/html/);});
  await check('anonymous bootstrap denied',async()=>verifyResponse(await request('/api/bootstrap'),401));
  await check('foreign origin denied',async()=>verifyResponse(await request('/api/health',{headers:{Origin:'https://example.invalid'}}),403));
  await check('fresh database needs setup',async()=>assert.equal(verifyResponse(await request('/api/auth/status'),200).needsSetup,true));
  await check('administrator creation',async()=>{const x=verifyResponse(await request('/api/auth/setup-admin',{method:'POST',body:{username:'acceptance',fullName:'Synthetic Test',password}}),201);assert.equal(x.user.role,'admin');assert.ok(x.token);token=x.token;});
  await check('duplicate administrator setup denied',async()=>verifyResponse(await request('/api/auth/setup-admin',{method:'POST',body:{username:'other',fullName:'Synthetic Other',password}}),409));
  await check('authenticated bootstrap, no demo sales',async()=>{const x=verifyResponse(await request('/api/bootstrap',{auth:true}),200);assert.deepEqual(x.transactions,[]);});
  await check('cashier shift start',async()=>{shift=verifyResponse(await request('/api/shifts/start',{method:'POST',auth:true,body:{openingCash:500}}),201);assert.equal(shift.expectedCash,500);});
  await check('duplicate shift denied',async()=>verifyResponse(await request('/api/shifts/start',{method:'POST',auth:true,body:{openingCash:500}}),409));
  const write = async (url, body, status = 201, method = 'POST') =>
    { const result = await request('/api'+url, {method, body, auth:true}); assert.equal(result.status,status,`${method} ${url} expected ${status}, got ${result.status}: ${result.body?.error || ""}`); return result.body; };
  const state = async () => verifyResponse(await request('/api/bootstrap', {auth:true}), 200);
  const makeOrder = (type, tender, extra = {}) => {
    const tax = DEFAULT_SETTINGS.taxAndCurrency;
    const config = {quantity:2, pages:1, copies:1, width:1, height:1, dimensionUnit:'in',
      designFee:0, laborFee:0, isRush:false, selectedAttributes:{}};
    const calc = calculateServicePrice(service, config, tax);
    const item = {id:randomUUID(), serviceId:service.id, serviceName:service.name, config,
      ...calc, discountType:'none', discountValue:0, consumables:service.consumables};
    Object.assign(item, calculateCartItemTotals(item, tax));
    const totals = calculateOrderTotals([item], 'none', 0, tax);
    const amountPaid = Math.min(totals.totalAmount, tender);
    return {id:randomUUID(), clientMutationId:randomUUID(), type, items:[item], ...totals,
      shiftId:shift.id, orderDiscountType:'none', orderDiscountValue:0,
      customerId:customer.id, customerName:customer.name, amountPaid,
      balanceDue:totals.totalAmount-amountPaid, changeAmount:tender-amountPaid,
      paymentStatus:amountPaid===totals.totalAmount?'paid':amountPaid?'partial':'unpaid',
      payments:tender?[{methodId:'cash',methodType:'cash',amount:tender,verificationStatus:'verified'}]:[],
      ...extra};
  };
  await check('fresh business identity contains no fictional registration details', async () => {
    const {branding,taxAndCurrency} = (await state()).settings;
    for (const key of ['businessName','storeId','address','phone','email','taxRegistrationNumber','receiptFooter']) assert.equal(branding[key],'',key);
    assert.equal(branding.showQrOnReceipt,false);
    assert.equal(taxAndCurrency.currencyCode,'PHP');
    assert.equal(taxAndCurrency.taxEnabled,false);
  });
  await check('settings validation preserves authoritative configuration on rejection', async () => {
    const original = (await state()).settings;
    const valid = structuredClone(original);
    valid.branding.businessName = 'Synthetic Acceptance Shop';
    const saved = await write('/settings',valid,200,'PUT');
    assert.equal(saved.branding.businessName,valid.branding.businessName);
    const invalidCases = [
      {branding:valid.branding,tokens:valid.tokens},
      {...valid,taxAndCurrency:{...valid.taxAndCurrency,taxRatePercent:-1}},
      {...valid,taxAndCurrency:{...valid.taxAndCurrency,decimalPlaces:3}},
      {...valid,paymentMethods:[valid.paymentMethods[0],valid.paymentMethods[0]]},
      {...valid,paymentMethods:valid.paymentMethods.map(m=>({...m,enabled:false}))},
      {...valid,hiddenModules:['pos']},
      {...valid,receiptTemplate:{...valid.receiptTemplate,defaultPaperSize:'unknown'}},
      {...valid,branding:{...valid.branding,businessName:123}},
      {...valid,posLayout:{...valid.posLayout,gridColumnsDesktop:0}},
      {...valid,dashboardWidgets:[null]},
    ];
    for (const payload of invalidCases) {
      await write('/settings',payload,400,'PUT');
      assert.deepEqual((await state()).settings,saved);
    }
    const stale = structuredClone(valid);
    stale.branding.businessName = 'Synthetic stale edit';
    await write('/settings',stale,409,'PUT');
    assert.deepEqual((await state()).settings,saved);
    const restored = await write('/settings',{...original,updatedAt:saved.updatedAt},200,'PUT');
    assert.notEqual(restored.updatedAt,saved.updatedAt);
    assert.deepEqual(restored.branding,original.branding);
  });
  await check('expense centavo validation, Philippine business date and immutable void audit', async () => {
    const fixture={description:'Synthetic expense',category:'other',amount:25,clientMutationId:randomUUID()};
    for (const invalid of [{amount:'Infinity'},{amount:'25'},{amount:0.001},{amount:1000000001},{amount:-1},{amount:0},{amount:true},{description:' '},{category:'invalid'},{vendor:42},{expenseDate:'2026-02-30'},{expenseDate:'not-a-date'}]) {
      await write('/expenses',{...fixture,...invalid},400);
    }
    const date=()=>new Intl.DateTimeFormat('en-CA',{timeZone:'Asia/Manila',year:'numeric',month:'2-digit',day:'2-digit'}).format(new Date());
    const before=date();
    await write('/expenses',{...fixture,clientMutationId:undefined},400);
    const expense=await write('/expenses',fixture);
    const replay=await write('/expenses',fixture,200);assert.equal(replay.id,expense.id);assert.equal(replay.duplicate,true);
    await write('/expenses',{...fixture,amount:26},409);
    assert.ok([before,date()].includes(expense.expenseDate));
    assert.equal(expense.amount,25);
    assert.ok((await state()).expenses.some(e=>e.id===expense.id));
    await write('/expenses/'+expense.id,{},400,'DELETE');
    const reason='Synthetic duplicate invoice correction';
    assert.equal((await write('/expenses/'+expense.id,{reason},200,'DELETE')).duplicate,false);
    assert.equal((await write('/expenses/'+expense.id,{reason},200,'DELETE')).duplicate,true);
    await write('/expenses/'+expense.id,{reason:'different reason'},409,'DELETE');
    const data=await state();
    assert.ok(!data.expenses.some(e=>e.id===expense.id));
    assert.equal(data.auditLogs.filter(log=>log.entityId===expense.id&&log.action==='EXPENSE_VOIDED').length,1);
    assert.ok(data.auditLogs.some(log=>log.entityId===expense.id&&log.action==='EXPENSE_RECORDED'));
    const report=verifyResponse(await request('/api/reports/finance?from='+expense.expenseDate+'&to='+expense.expenseDate,{auth:true}),200);
    assert.ok(!report.expenses.some(e=>e.id===expense.id));
    const db=new DatabaseSync(path.join(sandbox,'data','printshop-pos.db'),{readOnly:true});
    try{
      const row=db.prepare('SELECT * FROM expenses WHERE id=?').get(expense.id);
      assert.equal(row.amount,25);assert.equal(row.description,fixture.description);assert.equal(row.void_reason,reason);assert.ok(row.voided_at&&row.voided_by);
    }finally{db.close();}
    const afterVoid=await write('/expenses',fixture,200);assert.equal(afterVoid.id,expense.id);assert.equal(afterVoid.voided,true);
    const tiny=await write('/expenses',{...fixture,clientMutationId:randomUUID(),amount:0.01});assert.equal(tiny.amount,0.01);
    await write('/expenses/'+tiny.id,{reason},200,'DELETE');
  });
  await check('synthetic catalog and customer setup', async () => {
    const category = await write('/categories',{name:'Acceptance Services'});
    stock = await write('/inventory',{name:'Acceptance Paper',unit:'sheet',quantityOnHand:20,unitCost:1});
    ink = await write('/inventory',{name:'Acceptance Ink',unit:'ml',quantityOnHand:10,unitCost:2});
    service = await write('/services',{name:'Acceptance Prints',categoryId:category.id,
      pricingMethod:'fixed',basePrice:20,requiresProductionJob:true,
      consumables:[{inventoryItemId:stock.id,quantityPerUnit:1},{inventoryItemId:ink.id,quantityPerUnit:0.25}]});
    customer = await write('/customers',{name:'Acceptance Customer'});
  });
  await check('retired custom option blocks old quote conversion and paired review',async()=>{
    const category=await write('/categories',{name:'Synthetic Options Acceptance'});
    const original={id:'option_original',label:'Original',priceDelta:2};
    const replacement={id:'option_replacement',label:'Replacement with same price',priceDelta:2};
    const group=option=>({key:'finishing',label:'Finishing',defaultOptionId:option.id,options:[option]});
    const configured=await write('/services',{sku:'ACCEPTANCE-CUSTOM',name:'Synthetic Binding',
      categoryId:category.id,pricingMethod:'fixed',basePrice:10,requiresConfiguration:true,
      attributeGroups:[group(original)]});
    const config={quantity:1,pages:1,copies:1,width:1,height:1,dimensionUnit:'in',designFee:0,laborFee:0,
      isRush:false,notes:'',selectedAttributes:{finishing:original.id}};
    const item={id:randomUUID(),serviceId:configured.id,serviceName:configured.name,config,
      ...calculateServicePrice(configured,config,DEFAULT_SETTINGS.taxAndCurrency),discountType:'none',discountValue:0};
    Object.assign(item,calculateCartItemTotals(item,DEFAULT_SETTINGS.taxAndCurrency));
    const totals=calculateOrderTotals([item],'none',0,DEFAULT_SETTINGS.taxAndCurrency);
    const terms={items:[item],...totals,shiftId:shift.id,orderDiscountType:'none',orderDiscountValue:0,changeAmount:0};
    const {transaction:quote}=await write('/transactions',{...terms,id:randomUUID(),clientMutationId:randomUUID(),
      type:'quotation',amountPaid:0,balanceDue:totals.totalAmount,paymentStatus:'unpaid',payments:[]});
    await write('/services/'+configured.id,{...configured,attributeGroups:[group(replacement)]},200,'PUT');
    const before=await state();
    const rejected=await write('/transactions',{...terms,id:randomUUID(),clientMutationId:randomUUID(),
      type:'sale',sourceOrderId:quote.id,amountPaid:totals.totalAmount,balanceDue:0,paymentStatus:'paid',
      payments:[{methodId:'cash',methodType:'cash',amount:totals.totalAmount,verificationStatus:'verified'}]},409);
    assert.match(rejected.error,/Invalid service option/);
    const review=await write('/sync/sale-review',{sku:configured.sku,quantity:1,cashCentavos:2000,
      supportsDocumentSelection:true},409);
    assert.match(review.error,/requires desktop configuration/);
    const after=await state();
    for(const key of ['inventory','stockMovements','transactions','customers','shifts']) assert.deepEqual(after[key],before[key]);
  });
  await check('authenticated minimal sync inventory identity',async()=>{
    assert.equal((await request('/api/sync/inventory')).status,401);
    const result=await request('/api/sync/inventory',{auth:true});
    const snap=verifyResponse(result,200);
    assert.equal(result.headers.get('cache-control'),'no-store');
    assert.ok(typeof snap.ownerId==='string'&&snap.ownerId.length>0);
    assert.ok(Number.isFinite(Date.parse(snap.serverTime)));
    const item=snap.items.find(i=>i.id===stock.id);
    assert.deepEqual(item,{id:stock.id,name:'Acceptance Paper',unit:'sheet',onHandHundredths:2000,reservedHundredths:0});
  });
  await check('hosted pilot local endpoint rejects unauthenticated and invalid requests',async()=>{
    assert.equal((await request('/api/sync/hosted-pilot',{method:'POST',body:{}})).status,401);
    assert.equal((await request('/api/sync/hosted-pilot',{method:'POST',body:{},auth:true})).status,400);
  });
  await check('authenticated minimal sync customer directory',async()=>{
    assert.equal((await request('/api/sync/customers')).status,401);
    const result=await request('/api/sync/customers',{auth:true});
    const snap=verifyResponse(result,200);
    assert.equal(result.headers.get('cache-control'),'no-store');
    assert.ok(typeof snap.ownerId==='string'&&Number.isFinite(Date.parse(snap.serverTime)));
    assert.deepEqual(snap.customers.find(c=>c.id===customer.id),{id:customer.id,name:'Acceptance Customer'});
    assert.ok(snap.customers.every(c=>Object.keys(c).sort().join(',')==='id,name'));
    const payload={clientMutationId:randomUUID(),name:'Synthetic synchronized customer'};
    const send=(body,auth=true)=>request('/api/sync/customers',{method:'POST',body,auth});
    assert.equal((await send(payload,false)).status,401);
    const attempts=await Promise.all([send(payload),send(payload)]);
    assert.deepEqual(attempts.map(r=>r.status).sort(),[200,201]);
    const applied=attempts.find(r=>r.status===201).body;
    assert.equal(applied.status,'applied');
    assert.deepEqual(attempts.find(r=>r.status===200).body,{...applied,status:'duplicate'});
    assert.equal((await send({...payload,name:'Altered'})).status,409);
    assert.equal((await send({...payload,discountPercent:99})).status,400);
    const updated=verifyResponse(await request('/api/sync/customers',{auth:true}),200);
    assert.equal(updated.customers.filter(c=>c.id===applied.customer.id).length,1);
    assert.deepEqual(updated.customers.find(c=>c.id===applied.customer.id),applied.customer);

  });
  await check('inventory numeric validation, reservations, rollback and movement preservation',async()=>{
    for(const patch of [{quantityOnHand:-1},{quantityOnHand:'Infinity'},{unitCost:true},{reservedQuantity:-1},{reservedQuantity:21},{name:42}]) {
      await write('/inventory',{name:'Invalid fixture',unit:'sheet',quantityOnHand:20,...patch},400);
    }
    const url='/inventory/'+stock.id;
    await write(url,{reservedQuantity:21},400,'PATCH');
    await write(url,{reservedQuantity:19},200,'PATCH');
    const before=await state();
    await write('/transactions',makeOrder('sale',50),409);
    const after=await state();
    assert.deepEqual(after.transactions,before.transactions);
    assert.deepEqual(after.stockMovements,before.stockMovements);
    assert.deepEqual(after.shifts,before.shifts);
    assert.deepEqual(after.customers,before.customers);
    assert.equal(after.inventory.find(i=>i.id===stock.id).quantityOnHand,20);
    const adjust=(payload,status=200)=>write(url+'/adjust',{clientMutationId:randomUUID(),...payload},status);
    for(const payload of [{quantityDelta:'Infinity'},{quantityDelta:true},{quantityDelta:0},{quantityDelta:0.001},{quantityDelta:1,movementType:'invalid'}]) await adjust(payload,400);
    await adjust({movementType:'wastage',quantityDelta:2},409);
    await write(url,undefined,409,'DELETE');
    assert.deepEqual((await state()).stockMovements,before.stockMovements);
    const purchase={clientMutationId:randomUUID(),movementType:'purchase',quantityDelta:2};
    await write(url+'/adjust',purchase,200);
    await write(url+'/adjust',purchase,200);
    assert.equal((await state()).inventory.find(i=>i.id===stock.id).quantityOnHand,22);
    await adjust({movementType:'wastage',quantityDelta:2});
    await write(url,{reservedQuantity:0},200,'PATCH');
    assert.equal((await state()).inventory.find(i=>i.id===stock.id).quantityOnHand,20);
    const empty=await write('/inventory',{name:'Unused empty fixture',unit:'sheet',quantityOnHand:0});
    await write('/inventory/'+empty.id,undefined,200,'DELETE');
    const history=await write('/inventory',{name:'Historical fixture',unit:'sheet',quantityOnHand:1});
    await write('/inventory/'+history.id+'/adjust',{clientMutationId:randomUUID(),movementType:'wastage',quantityDelta:1},200);
    await write('/inventory/'+history.id,undefined,409,'DELETE');
    assert.equal((await state()).stockMovements.filter(m=>m.inventoryItemId===history.id).length,2);
  });
  await check('purchase price and weighted average valuation are atomic and replay safe',async()=>{
    const item=await write('/inventory',{name:'Synthetic Purchase Cost',unit:'sheet',quantityOnHand:100,unitCost:2});
    const url='/inventory/'+item.id+'/adjust';
    const p={clientMutationId:randomUUID(),movementType:'purchase',quantityDelta:50,purchaseUnitCost:5};
    const before=await state();
    for(const patch of [{purchaseUnitCost:'5'},{purchaseUnitCost:-1},{movementType:'wastage'}])await write(url,{...p,...patch,clientMutationId:randomUUID()},400);
    assert.deepEqual((await state()).stockMovements,before.stockMovements);
    const result=await write(url,p,200);
    assert.equal(result.item.quantityOnHand,150);
    assert.equal(result.item.unitCost,3);
    assert.equal(result.movement.purchaseUnitCost,5);
    assert.equal(result.movement.unitCostAtMovement,5);
    assert.deepEqual(await write(url,p,200),result);
    await write(url,{...p,purchaseUnitCost:6},400);
    const current=await state();
    assert.equal(current.inventory.find(i=>i.id===item.id).unitCost,3);
    assert.equal(current.stockMovements.filter(m=>m.inventoryItemId===item.id).length,2);
    const later=await write(url,{clientMutationId:randomUUID(),movementType:'purchase',quantityDelta:10},200);
    assert.equal(later.item.unitCost,3);
    assert.equal(later.movement.purchaseUnitCost,undefined);
  });
  await check('second consumable shortage rolls back first deduction and checkout',async()=>{
    await write('/inventory/'+ink.id,{reservedQuantity:9.75},200,'PATCH');
    const before=await state();
    await write('/transactions',makeOrder('sale',50),409);
    const after=await state();
    for(const key of ['inventory','stockMovements','transactions','customers','shifts']) assert.deepEqual(after[key],before[key]);
    await write('/inventory/'+ink.id,{reservedQuantity:0},200,'PATCH');
  });
  await check('authoritative catalog checkout, tender/change and duplicate', async () => {
    const sale = makeOrder('sale',50);
    originalPaidRequest=structuredClone(sale);
    const beforeEstimate=await state();
    // The calculator's original preset rates are independent of the ordinary catalog.
    const printEstimate=calculateDynamicPrintQuote({width:3,height:2,dimensionUnit:'ft',
      paperTypeId:'tarpaulin_13oz',quantity:2},DEFAULT_SETTINGS.taxAndCurrency);
    assert.equal(printEstimate.finalTotal,300);
    assert.equal(sale.totalAmount,40);
    const afterEstimate=await state();
    for (const key of ['inventory','stockMovements','transactions','customers','shifts']) {
      assert.deepEqual(afterEstimate[key],beforeEstimate[key],`An estimate must not change ${key}`);
    }
    await write('/transactions',{...sale,items:[{...sale.items[0],unitPrice:1}]},409);
    paid = (await write('/transactions',sale)).transaction;
    assert.equal(paid.totalAmount,40);
    assert.equal(paid.changeAmount,10);
    assert.equal((await write('/transactions',sale,200)).duplicate,true);
    await write('/transactions',{...sale,notes:'Changed after submission'},409);
    await write('/transactions',{...sale,payments:[{...sale.payments[0],amount:60}],changeAmount:20},409);
    const data = await state();
    assert.equal(data.inventory.find(i=>i.id===stock.id).quantityOnHand,18);
    assert.equal(data.inventory.find(i=>i.id===ink.id).quantityOnHand,9.5);
    assert.equal(data.shifts.find(s=>s.id===shift.id).expectedCash,540);
  });
  await check('cash refund preserves physical stock history and reconciles shift once', async () => {
    const url = '/transactions/'+paid.id+'/refund';
    await write(url,{reason:'   '},400);
    assert.equal((await state()).transactions.find(t=>t.id===paid.id).paymentStatus,'paid');
    const recorded=await write(url,{reason:'Synthetic refund'},200);
    assert.equal(recorded.paymentStatus,'refunded');
    assert.equal(recorded.refundReason,'Synthetic refund');
    assert.deepEqual(recorded.receiptSnapshot,paid.receiptSnapshot);
    await write(url,{reason:'Duplicate refund'},409);
    const data = await state();
    assert.equal(data.inventory.find(i=>i.id===stock.id).quantityOnHand,18);
    assert.equal(data.shifts.find(s=>s.id===shift.id).expectedCash,500);
  });
  await check('quotation conversion, partial balance and production release', async () => {
    const quote = (await write('/transactions',makeOrder('quotation',0))).transaction;
    const payload = makeOrder('sale',15,{sourceOrderId:quote.id});
    partial = (await write('/transactions',payload)).transaction;
    await write('/transactions',makeOrder('sale',15,{sourceOrderId:quote.id}),409);
    const data = await state();
    assert.equal(data.customers.find(c=>c.id===customer.id).outstandingBalance,25);
    const job = data.printJobs.find(j=>j.transactionId===partial.id);
    const url = '/print-jobs/'+job.id;
    for (const productionStatus of ['in_production','quality_checking','ready_for_pickup']) {
      await write(url,{productionStatus},200,'PATCH');
    }
    await write(url,{productionStatus:'completed'},409,'PATCH');
    const collectionUrl='/customers/'+customer.id+'/pay-balance';
    const payment={amount:25,clientMutationId:randomUUID()};
    await write(collectionUrl,{amount:25},400);
    const first=await write(collectionUrl,payment,200);
    assert.equal(first.duplicate,false);assert.equal(first.outstandingBalance,0);
    const accepted=await state();
    const replay=await write(collectionUrl,payment,200);
    assert.equal(replay.duplicate,true);assert.equal(replay.clientMutationId,payment.clientMutationId);
    await write(collectionUrl,{...payment,amount:24},409);
    const another=await write('/customers',{name:'Synthetic Other Collection Customer'});
    await write('/customers/'+another.id+'/pay-balance',payment,409);
    const after=await state();
    assert.deepEqual(after.shifts,accepted.shifts);
    assert.deepEqual(after.transactions,accepted.transactions);
    assert.deepEqual(after.printJobs,accepted.printJobs);
    assert.deepEqual(after.customers.find(c=>c.id===customer.id),accepted.customers.find(c=>c.id===customer.id));
    assert.equal((await write(url,{productionStatus:'completed'},200,'PATCH')).productionStatus,'completed');
    const settled = await state();
    assert.equal(settled.customers.find(c=>c.id===customer.id).outstandingBalance,0);
    assert.equal(settled.shifts.find(s=>s.id===shift.id).expectedCash,540);
  });
  await check('cash void retains audit history and production edits preserve cancelled balance', async () => {
    const sale = (await write('/transactions',makeOrder('sale',0))).transaction;
    assert.equal((await write('/transactions/'+sale.id+'/void',{reason:'Synthetic void'},200)).paymentStatus,'voided');
    const data = await state();
    assert.ok(data.auditLogs.some(log=>log.entityId===sale.id && log.action==='TXN_VOIDED'));
    const job=data.printJobs.find(row=>row.transactionId===sale.id);
    assert.equal(job.remainingBalance,0);
    const edited=await write('/print-jobs/'+job.id,{instructions:'Synthetic pickup note'},200,'PATCH');
    assert.equal(edited.instructions,'Synthetic pickup note');
    for(const field of ['paymentStatus','depositAmount','remainingBalance','totalAmount']) assert.equal(edited[field],job[field],field);
    assert.equal(data.inventory.find(i=>i.id===stock.id).quantityOnHand,14);
  });
  await check('live backup and isolated recovery copy', async () => {
    const backup = path.join(sandbox,'backup.db'), recovery = path.join(sandbox,'recovery.db');
    snapshot(path.join(sandbox,'data','printshop-pos.db'),backup);
    snapshot(backup,recovery);
    const db = new DatabaseSync(recovery,{readOnly:true});
    try {
      assert.equal(db.prepare('SELECT payment_status FROM transactions WHERE id=?').get(partial.id).payment_status,'paid');
      assert.throws(()=>snapshot(backup,recovery),/refusing to overwrite/);
    } finally {db.close();}
  });
  await check('centavo precision rejects invalid tender and drawer values without financial side effects',async()=>{
    const before=await state();
    const sale=makeOrder('sale',50);
    for(const patch of [{amountPaid:39.99},{changeAmount:10.01},{payments:[{...sale.payments[0],amount:50.001}]}])await write('/transactions',{...sale,...patch,clientMutationId:randomUUID()},400);
    for(const value of [null,'10',true,0.001,-1]) {
      await write('/shifts/start',{openingCash:value},400);
      await write('/shifts/'+shift.id+'/movement',{type:'cash_in',amount:value,reason:'Invalid fixture'},400);
      await write('/shifts/'+shift.id+'/close',{actualCash:value},400);
    }
    const after=await state();
    assert.deepEqual(after.shifts,before.shifts);assert.deepEqual(after.customers,before.customers);assert.deepEqual(after.transactions,before.transactions);assert.deepEqual(after.stockMovements,before.stockMovements);
    const movementUrl='/shifts/'+shift.id+'/movement';
    const movement={type:'cash_in',amount:0.1,reason:'Centavo acceptance',clientMutationId:randomUUID()};
    await write(movementUrl,{type:'cash_in',amount:0.1,reason:'Missing reference'},400);
    const first=await write(movementUrl,movement,200);
    const accepted=await state();
    const replay=await write(movementUrl,movement,200);
    assert.equal(first.duplicate,false);assert.equal(replay.duplicate,true);assert.equal(replay.movementId,first.movementId);
    await write(movementUrl,{...movement,amount:0.2},409);
    await write(movementUrl,{...movement,reason:'Changed'},409);
    assert.deepEqual((await state()).shifts,accepted.shifts);
    await write('/shifts/'+shift.id+'/movement',{type:'cash_in',amount:0.2,reason:'Centavo acceptance',clientMutationId:randomUUID()},200);
    assert.equal((await state()).shifts.find(s=>s.id===shift.id).expectedCash,540.3);
    await write('/shifts/'+shift.id+'/movement',{type:'cash_out',amount:0.3,reason:'Centavo acceptance reversal',clientMutationId:randomUUID()},200);
    assert.equal((await state()).shifts.find(s=>s.id===shift.id).expectedCash,540);
  });
  await check('cashier shift close',async()=>{const x=verifyResponse(await request(`/api/shifts/${shift.id}/close`,{method:'POST',auth:true,body:{actualCash:540}}),200);assert.equal(x.discrepancy,0);});
  await check('database and session persist across restart',async()=>{await stop();await start();const x=verifyResponse(await request('/api/bootstrap',{auth:true}),200);assert.ok(x.shifts.some(s=>s.id===shift.id&&s.status==='closed'));});
  await check('historical receipt snapshot survives settings change, restart and duplicate submission',async()=>{
    const original=(await state()).settings;
    const before=(await state()).transactions.find(t=>t.id===paid.id);
    assert.ok(before.receiptSnapshot);
    assert.deepEqual(before.receiptSnapshot.branding,original.branding);
    const changed=await write('/settings',{...original,branding:{...original.branding,businessName:'Synthetic renamed historical shop'},taxAndCurrency:{...original.taxAndCurrency,currencySymbol:'USD',currencyCode:'USD'}},200,'PUT');
    try {
      await stop();await start();
      const after=(await state()).transactions.find(t=>t.id===paid.id);
      assert.deepEqual(after.receiptSnapshot,before.receiptSnapshot);
      const replay=await write('/transactions',{...originalPaidRequest,syncStatus:'pending_sync',receiptSnapshot:{branding:changed.branding,taxAndCurrency:changed.taxAndCurrency}},200);
      assert.equal(replay.duplicate,true);
      assert.deepEqual(replay.transaction.receiptSnapshot,before.receiptSnapshot);
    } finally {
      const current=(await state()).settings;
      await write('/settings',{...original,updatedAt:current.updatedAt},200,'PUT');
    }
  });
  await check('equipment checklist persists without changing stock, expenses or shop settings', async () => {
    const route='/equipment-checklist';
    const read=async()=>verifyResponse(await request('/api'+route,{auth:true}),200);
    verifyResponse(await request('/api'+route),401);
    const before=await state();
    const empty=await read();
    assert.deepEqual(empty,{revision:'',entries:[]});
    const printer={action:'save', revision:empty.revision, name:' Synthetic 4 ft printer ',kind:'equipment',ready:false};
    await write(route,{...printer,ready:'false'},400,'PUT');
    const created=await write(route,printer,200,'PUT');
    assert.equal(created.entries[0].name,'Synthetic 4 ft printer');
    await write(route,printer,409,'PUT');
    const withSupplies=await write(route,{action:'save',revision:created.revision,name:'Synthetic media roll',kind:'supply',ready:false},200,'PUT');
    const [first,second]=withSupplies.entries;
    const revised=await write(route,{...first,action:'save',revision:withSupplies.revision,ready:true},200,'PUT');
    assert.deepEqual(revised.entries,[{...first,ready:true},second]);
    assert.deepEqual((await read()).entries,revised.entries);
    await stop();await start();
    assert.deepEqual(await read(),revised);
    const exportData=verifyResponse(await request('/api/backup/export',{auth:true}),200);
    assert.deepEqual(exportData.equipment_checklist,revised.entries);
    const removed=await write(route,{action:'remove',revision:revised.revision,id:second.id},200,'PUT');
    assert.deepEqual(removed.entries,[{...first,ready:true}]);
    const after=await state();
    for (const key of ['inventory','stockMovements','expenses','settings']) assert.deepEqual(after[key],before[key]);
  });
  await check('cashier controls and sanitized bootstrap',async()=>{
    const cashierPassword = randomUUID();
    await write('/auth/users',{username:'acceptance-cashier',fullName:'Synthetic Cashier',
      role:'cashier',password:cashierPassword});
    const cashier = verifyResponse(await request('/api/auth/login',{
      method:'POST',body:{username:'acceptance-cashier',password:cashierPassword}
    }),200);
    const headers = {Authorization:'Bearer '+cashier.token};
    verifyResponse(await request('/api/equipment-checklist',{headers}),403);
    verifyResponse(await request('/api/supplier-documents?supplier=Synthetic',{headers}),403);
    verifyResponse(await request('/api/supplier-documents/example/download',{headers}),403);
    verifyResponse(await request('/api/equipment-checklist',{method:'PUT',headers,body:{action:'save',revision:'',name:'Forbidden',kind:'equipment',ready:false}}),403);
    verifyResponse(await request('/api/supplier-csv',{method:'POST',body:{action:'preview',csv:'sku,supplier\nSKU,Forbidden'},headers}),403);
    const bootstrap = await request('/api/bootstrap',{headers});
    assert.equal(bootstrap.headers.get('cache-control'),'no-store');
    const userRows = verifyResponse(bootstrap,200).users;
    for (const user of userRows) {
      assert.ok(Object.keys(user).every(key=>['id','username','fullName','email','role',
        'isActive','hasPin','preferredLandingModule','createdAt'].includes(key)));
    }
    verifyResponse(await request('/api/categories',{method:'POST',body:{name:'Forbidden'},headers}),403);
    const costItem=(await state()).inventory.find(i=>i.name==='Synthetic Purchase Cost');
    const payload={inventoryItemId:costItem.id,clientMutationId:randomUUID(),movementType:'purchase',quantityDelta:1,purchaseUnitCost:1};
    verifyResponse(await request('/api/inventory/'+costItem.id+'/adjust',{method:'POST',body:payload,headers}),403);
    const rejected=verifyResponse(await request('/api/sync/batch',{method:'POST',headers,body:{mutations:[{id:payload.clientMutationId,clientMutationId:payload.clientMutationId,ownerId:cashier.user.id,type:'ADJUST_INVENTORY',payload}]}}),200);
    assert.equal(rejected.results[0].status,'error');
    assert.match(rejected.results[0].error,/Only administrators/);
    assert.equal((await state()).inventory.find(i=>i.id===costItem.id).quantityOnHand,160);
    verifyResponse(await request('/api/transactions/'+paid.id+'/refund',
      {method:'POST',body:{reason:'Forbidden'},headers}),403);
    const saved=(await write('/transactions',makeOrder('held',0))).transaction;
    verifyResponse(await request('/api/transactions/'+saved.id+'/held',{method:'DELETE',headers}),403);
    assert.ok((await state()).transactions.some(t=>t.id===saved.id));
    await write('/transactions/'+saved.id+'/held',undefined,200,'DELETE');
    assert.ok((await state()).auditLogs.some(a=>a.action==='HELD_ORDER_DELETED'&&a.entityId===saved.id));
    await write('/transactions/'+paid.id+'/held',undefined,409,'DELETE');
    const customerUrl='/api/customers';
    for(const body of [{name:'Forbidden VIP',group:'vip'},{name:'Forbidden Discount',discountPercent:50}])verifyResponse(await request(customerUrl,{method:'POST',headers,body}),403);
    for(const body of [{name:'Invalid Group',group:'bad'},{name:'Invalid Discount',discountPercent:101},{name:'Invalid Discount Type',discountPercent:'10'},{name:'Invalid Points',loyaltyPoints:100},{name:123}])await write('/customers',body,400);
    const regular=verifyResponse(await request(customerUrl,{method:'POST',headers,body:{name:'Cashier Regular Customer'}}),201);
    assert.equal(regular.group,'regular');assert.equal(regular.discountPercent,0);assert.equal(regular.loyaltyPoints,0);
    const privileged=await write('/customers',{name:'Manager Approved Customer',group:'vip',discountPercent:10});
    assert.equal(privileged.discountPercent,10);
    assert.deepEqual(userRows.filter(u=>u.id!==cashier.user.id).map(u=>u.email),userRows.filter(u=>u.id!==cashier.user.id).map(()=>''));
    assert.deepEqual(verifyResponse(await request('/api/bootstrap',{headers}),200).auditLogs,[]);
    verifyResponse(await request('/api/backup/export',{headers}),403);
  });
  await check('concurrent financial replays and competing stock and collection requests',async()=>{
    const prior={shift,customer,stock,service};
    const parallel=16, results=[];
    const post=(url,body)=>request('/api'+url,{method:'POST',body,auth:true});
    const statuses=(responses,expected,label)=>assert.deepEqual(responses.map(r=>r.status).sort((a,b)=>a-b),expected.slice().sort((a,b)=>a-b),label+': '+responses.map(r=>r.status).join(','));
    const burst=async(label,url,payload,firstStatus)=>{
      const started=performance.now();
      const responses=await Promise.all(Array.from({length:parallel},()=>post(url,payload)));
      statuses(responses,[firstStatus,...Array(parallel-1).fill(200)],label);
      if(label!=='stock')assert.equal(responses.filter(r=>r.body.duplicate===false).length,1,label+' original');
      if(label!=='stock')assert.equal(responses.filter(r=>r.body.duplicate===true).length,parallel-1,label+' replay');
      results.push({label,requests:parallel,elapsedMs:Math.round(performance.now()-started),statusCounts:Object.fromEntries([...new Set(responses.map(r=>r.status))].map(code=>[code,responses.filter(r=>r.status===code).length]))});
      return responses;
    };
    try{
      shift=await write('/shifts/start',{openingCash:100});
      const category=await write('/categories',{name:'Concurrent Fixtures'});
      stock=await write('/inventory',{name:'Concurrent Paper',unit:'sheet',quantityOnHand:2,unitCost:1});
      service=await write('/services',{name:'Concurrent Print',categoryId:category.id,pricingMethod:'fixed',basePrice:20,requiresProductionJob:true,consumables:[{inventoryItemId:stock.id,quantityPerUnit:1}]});
      customer=await write('/customers',{name:'Concurrent Customer'});
      const sale=makeOrder('sale',15);
      const sales=await burst('sale','/transactions',sale,201);
      const id=sales[0].body.transaction.id;
      assert.ok(sales.every(r=>r.body.transaction.id===id&&r.body.transaction.receiptNumber===sales[0].body.transaction.receiptNumber));
      let data=await state();
      assert.equal(data.inventory.find(i=>i.id===stock.id).quantityOnHand,0);
      assert.equal(data.customers.find(c=>c.id===customer.id).outstandingBalance,25);
      assert.equal(data.shifts.find(s=>s.id===shift.id).expectedCash,115);
      assert.equal(data.printJobs.filter(j=>j.transactionId===id).length,1);
      const expense={category:'other',description:'Concurrent Expense',amount:12.34,clientMutationId:randomUUID(),expenseDate:'2026-01-01'};
      const expenses=await burst('expense','/expenses',expense,201);
      assert.ok(expenses.every(r=>r.body.id===expenses[0].body.id));
      const expenseId=expenses[0].body.id;
      await write('/expenses',{...expense,amount:12.35},409);
      const movement={type:'cash_in',amount:0.25,reason:'Concurrent Drawer Fixture',clientMutationId:randomUUID()};
      const drawer=await burst('drawer','/shifts/'+shift.id+'/movement',movement,200);
      assert.ok(drawer.every(r=>r.body.movementId===drawer[0].body.movementId&&r.body.expectedCash===115.25));
      const purchase={movementType:'purchase',quantityDelta:2,clientMutationId:randomUUID()};
      const adjusted=await burst('stock','/inventory/'+stock.id+'/adjust',purchase,200);
      assert.ok(adjusted.every(r=>JSON.stringify(r.body)===JSON.stringify(adjusted[0].body)));
      const collection={amount:10,clientMutationId:randomUUID()};
      const collected=await burst('collection','/customers/'+customer.id+'/pay-balance',collection,200);
      for(const [kind,record] of [['collection',collection],['drawer',movement],['expense',expense]])await write('/financial-requests/cancel',{kind,clientMutationId:record.clientMutationId,reason:'Synthetic reconciliation refusal',confirmedNoFundsMoved:true},409);
      assert.ok(collected.every(r=>r.body.outstandingBalance===15));
      // Different references compete for the same final receivable; only one can succeed.
      const competingCollections=await Promise.all(Array.from({length:2},()=>post('/customers/'+customer.id+'/pay-balance',{amount:15,clientMutationId:randomUUID()})));
      statuses(competingCollections,[200,409],'competing collection');
      // Four distinct sales compete for two remaining sheets, two sheets per sale.
      const competingSales=await Promise.all(Array.from({length:4},()=>post('/transactions',makeOrder('sale',40))));
      statuses(competingSales,[201,409,409,409],'competing sale');
      const accepted=competingSales.find(r=>r.status===201).body.transaction;
      data=await state();
      assert.equal(data.inventory.find(i=>i.id===stock.id).quantityOnHand,0);
      assert.equal(data.customers.find(c=>c.id===customer.id).outstandingBalance,0);
      assert.equal(data.customers.find(c=>c.id===customer.id).totalSpent,80);
      assert.equal(data.shifts.find(s=>s.id===shift.id).expectedCash,180.25);
      assert.equal(data.shifts.find(s=>s.id===shift.id).cashMovements.filter(m=>m.id===drawer[0].body.movementId).length,1);
      assert.equal(data.transactions.filter(t=>t.customerId===customer.id&&t.type==='sale').length,2);
      assert.equal(data.printJobs.filter(j=>[id,accepted.id].includes(j.transactionId)).length,2);
      const db=new DatabaseSync(path.join(sandbox,'data','printshop-pos.db'),{readOnly:true});
      try{
        const count=(sql,...args)=>db.prepare(sql).get(...args).n;
        assert.equal(count('SELECT COUNT(*) AS n FROM expenses WHERE client_mutation_id=?',expense.clientMutationId),1);
        assert.equal(count("SELECT COUNT(*) AS n FROM audit_logs WHERE entity_id=? AND action='EXPENSE_RECORDED'",expenseId),1);
        assert.equal(count('SELECT COUNT(*) AS n FROM balance_collections WHERE customer_id=?',customer.id),2);
        assert.equal(count("SELECT COUNT(*) AS n FROM stock_movements WHERE inventory_item_id=? AND movement_type='purchase'",stock.id),1);
        assert.equal(count('SELECT COUNT(*) AS n FROM drawer_movement_requests WHERE mutation_id=?',movement.clientMutationId),1);
      }finally{db.close();}
      await write('/shifts/'+shift.id+'/close',{actualCash:180.25,reconciliationNote:'Synthetic concurrency proof'},200);
      // The original identities are valid even after the shift is closed.
      assert.equal((await write('/transactions',sale,200)).duplicate,true);
      assert.equal((await write('/customers/'+customer.id+'/pay-balance',collection,200)).duplicate,true);
      assert.equal((await write('/shifts/'+shift.id+'/movement',movement,200)).duplicate,true);
      await write('/expenses/'+expenseId,{reason:'Synthetic concurrency fixture cleanup'},200,'DELETE');
      fs.writeFileSync(path.join(evidence,'concurrency-'+randomUUID()+'.json'),JSON.stringify({scope:'Isolated synthetic single-server HTTP concurrency; not production throughput benchmark',parallel,bursts:results,competingCollection:{accepted:1,rejected:1},competingSales:{accepted:1,rejected:3},stockAndFinancialEffectsVerified:true},null,2),{flag:'wx'});
    }finally{({shift,customer,stock,service}=prior);}
  });
  await check('confirmed unapplied financial cancellation survives replay, restart and backup',async()=>{
    const prior={shift,customer};
    const cancelUrl='/financial-requests/cancel';
    try{
      shift=await write('/shifts/start',{openingCash:0});
      customer=await write('/customers',{name:'Synthetic cancellation customer'});
      const collection={amount:1,clientMutationId:randomUUID()};
      const drawer={type:'cash_out',amount:1,reason:'Synthetic rejected drawer',clientMutationId:randomUUID()};
      const expense={category:'other',description:'Synthetic unapplied expense',amount:1,vendor:'',expenseDate:'2026-01-01',clientMutationId:randomUUID()};
      const scenarios=[['collection','/customers/'+customer.id+'/pay-balance',collection],['drawer','/shifts/'+shift.id+'/movement',drawer],['expense','/expenses',expense]];
      await write(scenarios[0][1],collection,409);
      await write(scenarios[1][1],drawer,409);
      const original=await state();
      for(const [kind,url,record] of scenarios){
        const body={kind,clientMutationId:record.clientMutationId,reason:'Synthetic manager reconciliation; no cash moved',confirmedNoFundsMoved:true};
        await write(cancelUrl,{...body,confirmedNoFundsMoved:false},400);
        await write(cancelUrl,{...body,reason:''},400);
        const first=await write(cancelUrl,body,200);
        assert.equal(first.kind,kind);assert.equal(first.clientMutationId,record.clientMutationId);assert.equal(first.status,'cancelled');assert.equal(first.duplicate,false);
        assert.deepEqual(await write(cancelUrl,{...body,reason:'Different retry reason'},200),{...first,duplicate:true});
        const refused=await write(url,record,409);assert.match(refused.error,/reference was cancelled/);
      }
      await stop();await start();
      for(const [kind,url,record] of scenarios) {
        await write(url,record,409);
        const replay=await write(cancelUrl,{kind,clientMutationId:record.clientMutationId,reason:'Synthetic confirmation after restart',confirmedNoFundsMoved:true},200);
        assert.equal(replay.duplicate,true);
      }
      const after=await state();
      for(const field of ['expenses','shifts','customers'])assert.deepEqual(after[field],original[field],field);
      const db=new DatabaseSync(path.join(sandbox,'data','printshop-pos.db'),{readOnly:true});
      try{
        const count=(q,...a)=>db.prepare(q).get(...a).n;
        for(const [kind,,record] of scenarios){
          assert.equal(count('SELECT COUNT(*) AS n FROM monetary_request_cancellations WHERE kind=? AND mutation_id=?',kind,record.clientMutationId),1);
          assert.equal(count("SELECT COUNT(*) AS n FROM audit_logs a JOIN monetary_request_cancellations c ON c.id=a.entity_id WHERE a.action='FINANCIAL_REQUEST_CANCELLED' AND c.kind=? AND c.mutation_id=?",kind,record.clientMutationId),1);
        }
      }finally{db.close();}
      // A submitted expense and its cancellation may arrive simultaneously; exactly one outcome is recorded.
      const racing={...expense,clientMutationId:randomUUID(),description:'Synthetic concurrent reconciliation'};
      const [apply,cancel]=await Promise.all([
        request('/api/expenses',{method:'POST',auth:true,body:racing}),
        request('/api'+cancelUrl,{method:'POST',auth:true,body:{kind:'expense',clientMutationId:racing.clientMutationId,reason:'Synthetic concurrent reconciliation',confirmedNoFundsMoved:true}})
      ]);
      assert.ok((apply.status===201&&cancel.status===409)||(apply.status===409&&cancel.status===200),JSON.stringify([apply.status,cancel.status]));
      if(apply.status===201)await write('/expenses/'+apply.body.id,{reason:'Synthetic fixture cleanup'},200,'DELETE');
      else assert.match(apply.body.error,/reference was cancelled/);
      await write('/shifts/'+shift.id+'/close',{actualCash:0,reconciliationNote:'Synthetic cancellation proof'},200);
    }finally{({shift,customer}=prior);}
  });
  await check('unrecorded paired sale cancellation preserves balances and fences late retries',async()=>{
    const prior=shift;
    const cancelUrl='/financial-requests/cancel';
    const body=id=>({kind:'sale',clientMutationId:id,reason:'Synthetic reconciliation; customer paid nothing',confirmedNoFundsMoved:true});
    const retry=async sale=>(await write('/sync/batch',{mutations:[{type:'CREATE_TRANSACTION',ownerId:sale.cashierId,clientMutationId:sale.clientMutationId,payload:sale}]},200)).results[0];
    try{
      await write(cancelUrl,body(originalPaidRequest.clientMutationId),409);
      shift=await write('/shifts/start',{openingCash:0});
      const category=await write('/categories',{name:'Synthetic sale recovery',color:'#334455'});
      const sku='RECON-'+randomUUID();
      await write('/services',{categoryId:category.id,sku,name:'Synthetic paired recovery',basePrice:10,pricingMethod:'fixed',unitLabel:'job',requiresConfiguration:false},201);
      const {sale}=await write('/sync/sale-review',{sku,quantity:1,cashCentavos:1000},200);
      await write('/shifts/'+shift.id+'/close',{actualCash:0,reconciliationNote:'Synthetic stale review'},200);
      const blocked=await retry(sale);
      assert.equal(blocked.status,'error');assert.equal(blocked.retryable,false);assert.match(blocked.error,/open shift/);
      const before=await state();
      await write(cancelUrl,{...body(sale.clientMutationId),confirmedNoFundsMoved:false},400);
      const cancelled=await write(cancelUrl,body(sale.clientMutationId),200);
      assert.equal(cancelled.status,'cancelled');assert.equal(cancelled.duplicate,false);
      assert.equal(cancelled.ownerId,sale.cashierId);assert.equal(cancelled.clientMutationId,sale.clientMutationId);
      assert.equal((await write(cancelUrl,body(sale.clientMutationId),200)).duplicate,true);
      await stop();await start();
      const late=await retry(sale);
      assert.equal(late.status,'error');assert.equal(late.retryable,false);assert.match(late.error,/reference was cancelled/);
      const after=await state();
      for(const field of ['transactions','inventory','shifts','customers'])assert.deepEqual(after[field],before[field],field);
      const db=new DatabaseSync(path.join(sandbox,'data','printshop-pos.db'),{readOnly:true});
      try{
        assert.equal(db.prepare("SELECT COUNT(*) AS n FROM monetary_request_cancellations WHERE kind='sale' AND mutation_id=?").get(sale.clientMutationId).n,1);
        assert.equal(db.prepare("SELECT COUNT(*) AS n FROM transactions WHERE client_mutation_id=?").get(sale.clientMutationId).n,0);
      }finally{db.close();}
    }finally{shift=prior;}
  });
  await check('read-only ledger review validates actual backup and detects corrupted copy',async()=>{
    const live=path.join(sandbox,'data','printshop-pos.db');
    const backup=path.join(sandbox,'ledger-review-clean.db');
    snapshot(live,backup);
    const digest=file=>createHash('sha256').update(fs.readFileSync(file)).digest('hex');
    const original=digest(backup);
    const clean=reviewSnapshot(backup);
    assert.equal(clean.status,'PASS',JSON.stringify(clean.findings));
    assert.equal(clean.databaseSha256,original);assert.equal(digest(backup),original);
    assert.ok(clean.counts.sales>0&&clean.counts.collections>0&&clean.counts.reversals>0);
    const corrupted=path.join(sandbox,'ledger-review-corrupted.db');
    fs.copyFileSync(backup,corrupted,fs.constants.COPYFILE_EXCL);
    const db=new DatabaseSync(corrupted);
    try{assert.equal(db.prepare("UPDATE transactions SET amount_paid=ROUND(amount_paid+0.01,2) WHERE id=(SELECT id FROM transactions WHERE type='sale' AND is_demo=0 LIMIT 1)").run().changes,1);}
    finally{db.close();}
    const badHash=digest(corrupted);
    const bad=reviewSnapshot(corrupted);
    assert.equal(bad.status,'REVIEW_REQUIRED');assert.ok(bad.findings.some(f=>f.code==='SALE_TOTAL_MISMATCH'));
    assert.equal(digest(corrupted),badHash);assert.equal(digest(backup),original);
    assert.ok(!JSON.stringify(bad).includes('payments_json'));
    fs.writeFileSync(path.join(evidence,'ledger-review-'+randomUUID()+'.json'),JSON.stringify({scope:clean.scope,cleanStatus:clean.status,cleanCounts:clean.counts,corruptStatus:bad.status,corruptFindingCodes:bad.findings.map(f=>f.code),snapshotUnchanged:true},null,2),{flag:'wx'});
  });
  await check('complete financial history beyond bootstrap caps and Manila midnight boundary',async()=>{
    const db=new DatabaseSync(path.join(sandbox,'data','printshop-pos.db'));
    const dates=['2020-01-01T15:59:59.999Z','2020-01-01T16:00:00.000Z','2020-01-02T15:59:59.999Z','2020-01-02T16:00:00.000Z'];
    try {
      db.exec('BEGIN');
      const sale=db.prepare("INSERT INTO transactions (id,receipt_number,client_mutation_id,type,cashier_id,cashier_name,items_json,subtotal,total_amount,amount_paid,payment_status,created_at) VALUES (?,?,?,'sale',?,?,'[]',10,10,10,'paid',?)");
      const expense=db.prepare("INSERT INTO expenses (id,category,description,amount,recorded_by,expense_date,created_at) VALUES (?,'other','Synthetic report fixture',2,'Acceptance',?,?)");
      for(let i=0;i<305;i++) sale.run('report-sale-'+i,'REPORT-'+i,'report-mutation-'+i,'acceptance','Acceptance',dates[1+i%2]);
      sale.run('report-before','REPORT-BEFORE','report-before','acceptance','Acceptance',dates[0]);
      sale.run('report-after','REPORT-AFTER','report-after','acceptance','Acceptance',dates[3]);
      for(let i=0;i<205;i++)expense.run('report-expense-'+i,'2020-01-02',dates[1]);
      expense.run('report-expense-before','2020-01-01',dates[0]);
      expense.run('report-expense-after','2020-01-03',dates[3]);
      db.exec('COMMIT');
    } finally {db.close();}
    const url='/api/reports/finance?from=2020-01-02&to=2020-01-02';
    verifyResponse(await request(url),401);
    for(const query of ['from=2020-02-30&to=2020-03-01','from=2020-01-03&to=2020-01-02','from=2020-01-02']) verifyResponse(await request('/api/reports/finance?'+query,{auth:true}),400);
    const report=verifyResponse(await request(url,{auth:true}),200);
    assert.equal(report.transactions.length,305);
    assert.equal(report.expenses.length,205);
    assert.equal(report.transactions.reduce((sum,t)=>sum+t.totalAmount,0),3050);
    const overview=summarizeSalesOverview(report.transactions);
    assert.equal(overview.count,305);
    assert.equal(overview.paidCents,305000);
    assert.equal(overview.balanceCents,0);
    assert.deepEqual(overview.days,[{date:'2020-01-02',count:305,billedCents:305000}]);
    const trend=summarizeRevenueTrend(report.transactions,report.from,report.to);
    assert.equal(trend.revenueCents,305000);
    assert.equal(trend.averageCents,305000);
    assert.deepEqual(trend.peak,{date:'2020-01-02',count:305,billedCents:305000});
    assert.equal(trend.growthPercent,null);
    assert.equal(report.expenses.reduce((sum,e)=>sum+e.amount,0),410);
    assert.ok(report.transactions.every(t=>/^report-sale-/.test(t.id)));
    assert.ok(report.expenses.every(e=>e.expenseDate==='2020-01-02'));
    const bootstrap=await state();
    assert.equal(bootstrap.transactions.length,300);
    assert.equal(bootstrap.expenses.length,200);
  });
  await check('supplier CSV is reviewed and atomic without changing stock or costs',async()=>{
    const item=await write('/inventory',{name:'Synthetic CSV Paper',sku:'0007',supplier:'Old Supplier',supplierContact:'keep@example.invalid',unit:'sheet',quantityOnHand:25,unitCost:2});
    const second=await write('/inventory',{name:'Synthetic CSV Ink',sku:'CSV-B',supplier:'Old Ink Supplier',unit:'ml',quantityOnHand:12,unitCost:3});
    const route='/supplier-csv';
    const csv='sku,supplier,supplier_contact,supplier_sku,lead_time_days\n0007,"New, Supplier",,0040,0\nCSV-B,New Ink Supplier,,,2';
    verifyResponse(await request('/api'+route,{method:'POST',body:{action:'preview',csv}}),401);
    await write(route,{action:'preview',csv:csv+'\nMISSING,Unknown,,,3'},400);
    const first=await write(route,{action:'preview',csv},200);
    assert.equal(first.changes[0].before.supplier,'Old Supplier');
    assert.equal(first.changes[0].after.supplierContact,'keep@example.invalid');
    assert.equal(first.changes[0].after.supplierSku,'0040');
    assert.equal((await state()).inventory.find(row=>row.id===item.id).supplier,'Old Supplier');
    await write('/inventory/bulk',{ids:[second.id],supplier:'Concurrent Ink Supplier'},200,'PATCH');
    await write(route,{action:'apply',csv,revision:first.revision},409);
    assert.equal((await state()).inventory.find(row=>row.id===item.id).supplier,'Old Supplier');
    const refreshed=await write(route,{action:'preview',csv},200);
    const before=await state();
    assert.deepEqual(await write(route,{action:'apply',csv,revision:refreshed.revision},200),{updated:2});
    await write(route,{action:'apply',csv,revision:refreshed.revision},409);
    const after=await state();
    assert.equal(after.inventory.find(row=>row.id===item.id).supplier,'New, Supplier');
    assert.equal(after.inventory.find(row=>row.id===second.id).leadTimeDays,2);
    for (const id of [item.id,second.id]) for (const field of ['quantityOnHand','unitCost','reservedQuantity']) {
      assert.equal(after.inventory.find(row=>row.id===id)[field],before.inventory.find(row=>row.id===id)[field]);
    }
    assert.deepEqual(after.stockMovements,before.stockMovements);
    assert.deepEqual(after.expenses,before.expenses);
  });
  await check('supplier order recording is replay-safe and independent of receiving stock',async()=>{
    const item=await write('/inventory',{name:'Order test paper',supplier:'Order test supplier',unit:'sheet',quantityOnHand:0});
    const order={supplier:'Order test supplier',reference:'PO-123',lines:[{id:item.id,quantity:5}]};
    verifyResponse(await request('/api/supplier-orders'),401);
    await write('/supplier-orders',order,201);
    await write('/supplier-orders',order,200);
    await write('/supplier-orders',{...order,lines:[{id:item.id,quantity:6}]},409);
    const history=verifyResponse(await request('/api/supplier-orders',{auth:true}),200);
    assert.equal(history.orders.filter(o=>o.reference===order.reference).length,1);
    assert.deepEqual(history.orders.find(o=>o.reference===order.reference).lines,[{name:item.name,unit:'sheet',quantity:5}]);
    const saved=history.orders.find(o=>o.reference===order.reference);
    const delivery='/supplier-orders/'+saved.sequence+'/delivery';
    assert.equal(saved.expectedDelivery,null);
    assert.equal(saved.actualDelivery,null);
    assert.equal(saved.deliveryRevision,0);
    await write(delivery,{expected:'2025-02-29',actual:null,revision:0},400,'PUT');
    await write(delivery,{expected:'2025-01-10',actual:'2099-01-01',revision:0},400,'PUT');
    await write(delivery,{expected:'2025-01-10',actual:null,revision:0},200,'PUT');
    const score=async()=>verifyResponse(await request('/api/supplier-orders/delivery-performance',{auth:true}),200)
      .suppliers.find(s=>s.supplier===order.supplier);
    verifyResponse(await request('/api/supplier-orders/delivery-performance'),401);
    assert.deepEqual(await score(),{supplier:order.supplier,orders:1,tracked:0,onTime:0,awaiting:1,overdue:1,avgLateDays:null});
    await write(delivery,{expected:'2025-01-10',actual:'2025-01-12',revision:0},409,'PUT');
    await write(delivery,{expected:'2025-01-10',actual:'2025-01-12',revision:1},200,'PUT');
    await write(delivery,{expected:'2025-01-10',actual:'2025-01-12',revision:1},200,'PUT');
    const persisted=verifyResponse(await request('/api/supplier-orders',{auth:true}),200).orders.find(o=>o.sequence===saved.sequence);
    assert.equal(persisted.actualDelivery,'2025-01-12');
    assert.equal(persisted.deliveryRevision,2);
    await write(delivery,{expected:'2025-01-10',actual:null,revision:2},400,'PUT');
    assert.deepEqual(await score(),{supplier:order.supplier,orders:1,tracked:1,onTime:0,awaiting:0,overdue:0,avgLateDays:2});
    assert.equal((await state()).auditLogs.filter(a=>a.action==='SUPPLIER_DELIVERY_UPDATED'&&a.entityId===String(saved.sequence)).length,2);
    const beforeScoreExpansion=await state();
    const fixtures=[
      {reference:'PO-ON-TIME',expected:'2025-01-10',actual:'2025-01-10'},
      {reference:'PO-LATE',expected:'2025-01-10',actual:'2025-01-13'},
      {reference:'PO-AWAITING',expected:'2099-12-01',actual:null},
      {reference:'PO-OVERDUE',expected:'2025-01-10',actual:null},
      {reference:'PO-NO-DATE'},
    ];
    for(const fixture of fixtures) {
      await write('/supplier-orders',{...order,reference:fixture.reference},201);
      if(fixture.expected) {
        const row=verifyResponse(await request('/api/supplier-orders',{auth:true}),200).orders.find(o=>o.reference===fixture.reference);
        await write('/supplier-orders/'+row.sequence+'/delivery',{expected:fixture.expected,actual:fixture.actual,revision:0},200,'PUT');
      }
    }
    assert.deepEqual(await score(),{supplier:order.supplier,orders:6,tracked:3,onTime:1,awaiting:2,overdue:1,avgLateDays:2.5});
    const afterScoreExpansion=await state();
    assert.deepEqual(afterScoreExpansion.inventory,beforeScoreExpansion.inventory);
    assert.deepEqual(afterScoreExpansion.stockMovements,beforeScoreExpansion.stockMovements);
    const priced={...order,reference:'PO-QUOTED',lines:[{...order.lines[0],quote:{currency:'PHP',unitMinor:275}}]};
    await write('/supplier-orders',{...priced,lines:[{...priced.lines[0],quote:{currency:'PHP',unitMinor:2.75}}]},400);
    await write('/supplier-orders',{...priced,lines:[{...priced.lines[0],quote:{currency:'<p>',unitMinor:275}}]},400);
    await write('/supplier-orders',priced,201);
    await write('/supplier-orders',priced,200);
    await write('/supplier-orders',{...priced,lines:[{...priced.lines[0],quote:{currency:'PHP',unitMinor:276}}]},409);
    const priorQuote=verifyResponse(await request('/api/supplier-orders',{auth:true}),200).orders.find(o=>o.reference==='PO-QUOTED');
    assert.deepEqual(priorQuote.lines,[{name:item.name,unit:'sheet',quantity:5,quote:{currency:'PHP',unitMinor:275}}]);
    const afterQuote=await state();
    assert.deepEqual(afterQuote.inventory,beforeScoreExpansion.inventory);
    assert.deepEqual(afterQuote.stockMovements,beforeScoreExpansion.stockMovements);
    assert.deepEqual(afterQuote.expenses,beforeScoreExpansion.expenses);

    assert.equal((await state()).inventory.find(i=>i.id===item.id).quantityOnHand,0);
  });
  await check('supplier documents are private, bounded and survive restart',async()=>{
    const supplier='Synthetic document supplier';
    await write('/inventory',{name:'Document test item',supplier,unit:'sheet',quantityOnHand:0});
    const payload={supplier,name:'Synthetic quote.pdf',kind:'quotation',base64:Buffer.from('%PDF-1.4\n%%EOF\n').toString('base64')};
    const listings='/api/supplier-documents?supplier='+encodeURIComponent(supplier);
    verifyResponse(await request(listings),401);
    await write('/supplier-documents',{...payload,supplier:'Unassigned sample supplier'},404);
    await write('/supplier-documents',{...payload,name:'../test.pdf'},400);
    await write('/supplier-documents',{...payload,name:'different.png'},400);
    await write('/supplier-documents',{...payload,base64:Buffer.alloc(1048577).toString('base64')},400);
    const document=await write('/supplier-documents',payload,201);
    assert.equal((await write('/supplier-documents',payload,200)).id,document.id);
    await stop();await start();
    const response=verifyResponse(await request(listings,{auth:true}),200);
    assert.deepEqual(response.files,[document]);
    const url='/api/supplier-documents/'+document.id+'/download';
    verifyResponse(await request(url),401);
    const file=await request(url,{auth:true});
    assert.equal(file.status,200);
    assert.equal(file.body,Buffer.from(payload.base64,'base64').toString());
    assert.match(file.headers.get('content-disposition'),/^attachment/);
    assert.equal(file.headers.get('x-content-type-options'),'nosniff');
    assert.equal(file.headers.get('cache-control'),'no-store');
    const duplicate=await write('/supplier-documents',{...payload,kind:'invoice'},201);
    await write('/supplier-documents/'+duplicate.id,undefined,200,'DELETE');
    verifyResponse(await request('/api/supplier-documents/'+duplicate.id+'/download',{auth:true}),404);
    assert.equal((await state()).inventory.find(i=>i.name==='Document test item').quantityOnHand,0);
  });
  await check('complete item history pagination beyond bootstrap limits',async()=>{
    const item=await write('/inventory',{name:'Synthetic Long History',unit:'sheet',quantityOnHand:0});
    const db=new DatabaseSync(path.join(sandbox,'data','printshop-pos.db'));
    try{
      const insert=db.prepare("INSERT INTO stock_movements(id,inventory_item_id,item_name,movement_type,quantity_delta,balance_after,performed_by,created_at,purchase_unit_cost) VALUES (?,?,?,'purchase',1,?,'Acceptance',?,?)");
      db.exec('BEGIN');
      for(let i=0;i<205;i++)insert.run('long-history-'+String(i).padStart(4,'0'),item.id,item.name,i+1,'2020-01-01T00:00:00.000Z',i%2===0?i:null);
      db.exec('COMMIT');
    }finally{db.close();}
    const url='/api/inventory/'+item.id+'/history';
    verifyResponse(await request(url),401);
    for(const q of ['limit=0','limit=101','offset=-1','snapshot=x'])verifyResponse(await request(url+'?'+q,{auth:true}),400);
    const first=verifyResponse(await request(url+'?limit=100',{auth:true}),200);
    assert.equal(first.total,205);assert.equal(first.movements.length,100);
    assert.equal(first.summary.count,103);assert.equal(first.summary.minimum,0);assert.equal(first.summary.maximum,204);
    assert.equal(first.purchasePoints.length,103);
    await write('/inventory/'+item.id+'/adjust',{clientMutationId:randomUUID(),movementType:'purchase',quantityDelta:1,purchaseUnitCost:3},200);
    const ids=first.movements.map(m=>m.id);
    for(const offset of [100,200]){
      const page=verifyResponse(await request(url+'?limit=100&offset='+offset+'&snapshot='+first.snapshot,{auth:true}),200);
      assert.equal(page.total,205);ids.push(...page.movements.map(m=>m.id));
    }
    assert.equal(new Set(ids).size,205);assert.equal(ids.length,205);
    const refreshed=verifyResponse(await request(url,{auth:true}),200);
    assert.equal(refreshed.total,206);
    assert.equal(refreshed.summary.count,104);
    assert.equal(refreshed.purchasePoints.at(-1).purchaseUnitCost,3);
  });
  await check('archive and restore preserve movements and prevent inactive stock operations',async()=>{
    const item=await write('/inventory',{name:'Synthetic Archive Fixture',unit:'sheet',quantityOnHand:2,unitCost:1});
    const url='/inventory/'+item.id;
    await write(url+'/archive',{reason:'Discontinued'},409);
    await write(url+'/adjust',{clientMutationId:randomUUID(),movementType:'wastage',quantityDelta:2},200);
    const before=verifyResponse(await request('/api/inventory/'+item.id+'/history',{auth:true}),200);
    await write(url+'/archive',{reason:''},400);
    const archived=await write(url+'/archive',{reason:'Discontinued'},200);
    assert.ok(archived.archivedAt);
    assert.equal((await state()).inventory.some(i=>i.id===item.id),false);
    const list=verifyResponse(await request('/api/inventory/archived',{auth:true}),200);
    assert.equal(list.items.find(i=>i.id===item.id).archiveReason,'Discontinued');
    await write(url,{name:'Forbidden edit'},409,'PATCH');
    await write(url+'/adjust',{clientMutationId:randomUUID(),movementType:'purchase',quantityDelta:1},409);
    await write(url,undefined,409,'DELETE');
    assert.deepEqual(verifyResponse(await request('/api/inventory/'+item.id+'/history',{auth:true}),200).movements,before.movements);
    const restored=await write(url+'/restore',{},200);
    assert.equal(restored.archivedAt,undefined);
    assert.ok((await state()).inventory.some(i=>i.id===item.id));
    assert.deepEqual(verifyResponse(await request('/api/inventory/'+item.id+'/history',{auth:true}),200).movements,before.movements);
  });
  await check('demand forecasts early reorder from recorded usage without placing orders',async()=>{
    const item=await write('/inventory',{name:'Synthetic API Forecast Paper',unit:'sheet',
      quantityOnHand:30,reservedQuantity:2,reorderLevel:22,reorderQuantity:0,leadTimeDays:14});
    const low=await write('/inventory',{name:'Synthetic API Already Low',unit:'sheet',quantityOnHand:1,reorderLevel:5});
    const adjust=(body)=>write('/inventory/'+item.id+'/adjust',{clientMutationId:randomUUID(),...body},200);
    const daysAgo=days=>new Date(Date.now()-days*86400000).toISOString();
    await adjust({movementType:'job_usage',quantityDelta:3,occurredAt:daysAgo(19.5)});
    await adjust({movementType:'wastage',quantityDelta:2,occurredAt:daysAgo(1)});
    await adjust({movementType:'purchase',quantityDelta:1,purchaseUnitCost:1});
    const url='/api/inventory/demand?view=early-reorder';
    const read=async()=>{
      const response=await request(url,{auth:true});
      assert.equal(response.headers.get('cache-control'),'no-store');
      return verifyResponse(response,200).rows;
    };
    verifyResponse(await request(url),401);
    verifyResponse(await request('/api/inventory/demand?view=invalid',{auth:true}),400);
    const before=await state();
    const rows=await read();
    assert.equal(rows.some(row=>row.id===low.id),false);
    const result=rows.find(row=>row.id===item.id);
    assert.equal(result.available,24);
    assert.equal(result.threshold,22);
    assert.equal(result.suggestedOrder,10);
    assert.deepEqual((await state()).inventory,before.inventory);
    await adjust({movementType:'purchase',quantityDelta:10,purchaseUnitCost:1});
    assert.equal((await read()).some(row=>row.id===item.id),false);
  });
  await check('persistent alert acknowledgment rejects stale shortage episodes',async()=>{
    const item=await write('/inventory',{name:'Synthetic Alert Epoch',unit:'sheet',quantityOnHand:1,reorderLevel:5,minimumThreshold:2});
    const list=async()=>verifyResponse(await request('/api/inventory/alerts',{auth:true}),200).alerts;
    const find=async()=>(await list()).find(a=>a.itemId===item.id);
    const first=await find();assert.equal(first.read,false);
    await write('/inventory/alerts/read',{alerts:[first]},200);
    assert.equal((await find()).read,true);
    await write('/inventory/'+item.id+'/adjust',{clientMutationId:randomUUID(),movementType:'purchase',quantityDelta:10},200);
    assert.equal(await find(),undefined);
    await write('/inventory/'+item.id+'/adjust',{clientMutationId:randomUUID(),movementType:'wastage',quantityDelta:10},200);
    const renewed=await find();assert.notEqual(renewed.epoch,first.epoch);assert.equal(renewed.read,false);
    await write('/inventory/alerts/read',{alerts:[first]},409);
    await write('/inventory/alerts/read',{alerts:[renewed]},200);
    assert.equal((await find()).read,true);
    verifyResponse(await request('/api/inventory/alerts'),401);
  });
  await check('transaction mutation identity survives held-order deletion and quarantines legacy replay',async()=>{
    const held=makeOrder('held',0);
    const stored=(await write('/transactions',held)).transaction;
    await write('/transactions/'+stored.id+'/held',undefined,200,'DELETE');
    assert.equal((await state()).transactions.some(t=>t.id===stored.id),false);
    await write('/transactions',held,409);
    assert.equal((await state()).transactions.some(t=>t.id===stored.id),false);
    const db=new DatabaseSync(path.join(sandbox,'data','printshop-pos.db'));
    try{db.prepare('DELETE FROM transaction_request_identities WHERE mutation_id=?').run(originalPaidRequest.clientMutationId);}
    finally{db.close();}
    await write('/transactions',originalPaidRequest,409);
    const stateAfter=await state();
    // Historical test fixtures may push the original sale out of bootstrap; verify durable identity directly.
    const verify=new DatabaseSync(path.join(sandbox,'data','printshop-pos.db'),{readOnly:true});
    try{assert.equal(verify.prepare('SELECT COUNT(*) AS n FROM transactions WHERE client_mutation_id=?').get(originalPaidRequest.clientMutationId).n,1);}
    finally{verify.close();}
  });
  await check('complete versioned SQLite backup preserves financial recovery and business export excludes credentials',async()=>{
    const live=path.join(sandbox,'data','printshop-pos.db'),target=path.join(sandbox,'financial-complete.db');
    snapshot(live,target);
    const a=new DatabaseSync(live,{readOnly:true}),b=new DatabaseSync(target,{readOnly:true});
    try{
      assert.equal(b.prepare('PRAGMA user_version').get().user_version,5);
      for(const table of ["transaction_request_identities","inventory_mutation_results","applied_mutations","users","sessions","app_settings","categories","services","supply_categories","inventory_items","stock_movements","customers","transactions","order_conversions","print_jobs","expenses","cashier_shifts","transaction_reversals","drawer_movement_requests","balance_collection_requests","balance_collections","audit_logs","inventory_alert_epochs","inventory_alert_reads","monetary_request_cancellations","supplier_orders","supplier_documents"]){
        const query='SELECT * FROM '+table+' ORDER BY rowid';
        assert.deepEqual(b.prepare(query).all(),a.prepare(query).all(),table);
      }
      for(const table of ['transaction_request_identities','balance_collection_requests','drawer_movement_requests','inventory_mutation_results','stock_movements','audit_logs','monetary_request_cancellations','supplier_orders','supplier_documents'])assert.ok(b.prepare('SELECT COUNT(*) AS n FROM '+table).get().n>0,table);
    }finally{a.close();b.close();}
    const missingOrders = path.join(sandbox, 'missing-orders.db');
    fs.copyFileSync(target, missingOrders);
    const damaged = new DatabaseSync(missingOrders);
    try { damaged.exec('DROP TABLE supplier_orders'); } finally { damaged.close(); }
    assert.throws(() => snapshot(missingOrders,path.join(sandbox,'missing-orders-copy.db')), /missing required tables: supplier_orders/);
    // A versioned backup missing its cancellation ledger must not be restored.
    const broken=path.join(sandbox,'financial-incomplete.db');fs.copyFileSync(target,broken,fs.constants.COPYFILE_EXCL);
    const brokenDb=new DatabaseSync(broken);try{brokenDb.exec('DROP TABLE monetary_request_cancellations');}finally{brokenDb.close();}
    assert.throws(()=>snapshot(broken,path.join(sandbox,'should-not-exist.db')),/missing required tables/);
    const response=await request('/api/backup/export',{auth:true});
    const exported=verifyResponse(response,200);
    assert.equal(response.headers.get('cache-control'),'no-store');
    assert.equal(exported.schemaVersion,'1.2.0');assert.equal(exported.restorable,false);assert.equal(exported.exportKind,'business-data-only');
    assert.ok(exported.supplier_orders.some(order=>JSON.parse(order.lines_json).length>0));
    assert.ok(exported.supplier_orders.every(order=>!('request_json' in order)));
    assert.ok(exported.supplier_documents.some(doc=>doc.name==='Synthetic quote.pdf'));
    assert.ok(exported.supplier_documents.every(doc=>!('file_bytes' in doc)&&!('digest' in doc)));

    for(const table of ['stock_movements','cashier_shifts','transaction_reversals','balance_collections','audit_logs','transactions','customers'])assert.ok(Array.isArray(exported[table]),table);
    for(const table of ['transaction_request_identities','balance_collection_requests','drawer_movement_requests','inventory_mutation_results','applied_mutations','inventory_alert_reads','inventory_alert_epochs','monetary_request_cancellations'])assert.ok(!(table in exported),table);
    verifyResponse(await request('/api/backup/export'),401);
    assert.ok(!('users' in exported)&&!('sessions' in exported)&&!('session_secret' in exported));
    assert.ok(exported.expenses.every(e=>!('request_digest' in e)&&!('client_mutation_id' in e)&&!('actor_id' in e)));
    assert.ok(!JSON.stringify(exported).includes('password_hash')&&!JSON.stringify(exported).includes('pin_hash'));
  });
  await check('document price matrix, selected stock, immutable receipt and idempotent checkout', async () => {
    const docShift = await write('/shifts/start',{openingCash:0});
    const category = await write('/categories',{name:'Document matrix fixtures'});
    const papers = await Promise.all(PAPER_SIZES.map(size=>write('/inventory',{
      name:`Synthetic ${size} Bondpaper`,unit:'sheet',itemType:'consumable',quantityOnHand:7,
    })));
    const noStock = await write('/inventory',{name:'Empty A3 Bond Paper',unit:'sheet',itemType:'consumable',quantityOnHand:0});
    const ink = await write('/inventory',{name:'Synthetic document ink',unit:'ml',quantityOnHand:6});
    const rows = PAPER_SIZES.map((size,i)=>({size,inventoryItemId:papers[i].id,
      rates:{bw:1+i,color:[7.25,9.5,8.75,12][i]}}));
    const body={sku:'PAIR-MATRIX',name:'Synthetic matrix print',categoryId:category.id,pricingMethod:'per_page',unitLabel:'page',
      requiresConfiguration:true,allowPagesAndCopies:true,allowCustomDimensions:false,basePrice:0,
      consumables:[{inventoryItemId:ink.id,quantityPerUnit:0.25}],attributeGroups:makeDocumentGroups(rows)};
    const document = await write('/services',body);
    await write('/services',{...body,attributeGroups:makeDocumentGroups([{...rows[0],inventoryItemId:papers[1].id}])},409);
    await write('/services',{...body,consumables:[{inventoryItemId:papers[0].id,quantityPerUnit:1}]},409);
    const getStock=async()=>{const snap=await state(); return [...papers,ink,noStock].map(p=>snap.inventory.find(q=>q.id===p.id).quantityOnHand);};
    const line=(svc,size,mode,pages)=>{
      const config={quantity:1,pages,copies:1,width:1,height:1,dimensionUnit:'ft',designFee:0,laborFee:0,isRush:false,notes:'',
        selectedAttributes:{paperSize:size,colorMode:mode}};
      const item={id:randomUUID(),serviceId:svc.id,serviceName:svc.name,config,...calculateServicePrice(svc,config,DEFAULT_SETTINGS.taxAndCurrency),
        discountType:'none',discountValue:0};
      return {...item,...calculateCartItemTotals(item,DEFAULT_SETTINGS.taxAndCurrency)};
    };
    const saleFor=(items)=>{
      const totals=calculateOrderTotals(items,'none',0,DEFAULT_SETTINGS.taxAndCurrency);
      return {id:randomUUID(),clientMutationId:randomUUID(),type:'sale',shiftId:docShift.id,items,...totals,
        orderDiscountType:'none',orderDiscountValue:0,amountPaid:totals.totalAmount,balanceDue:0,changeAmount:0,
        paymentStatus:'paid',payments:[{methodId:'cash',methodType:'cash',amount:totals.totalAmount,verificationStatus:'verified'}]};
    };
    for (const row of rows) for (const [mode,rate] of Object.entries(row.rates)) {
      const item=line(document,row.size,mode,1);
      assert.equal(item.unitPrice,rate);
      assert.deepEqual(item.consumables.map(b=>b.inventoryItemId),[ink.id,row.inventoryItemId]);
    }
    const sale=saleFor([line(document,'A4','color',2),line(document,'Short','bw',1)]);
    const stored=(await write('/transactions',sale)).transaction;
    assert.equal(stored.totalAmount,20);
    assert.deepEqual(stored.items.map(i=>i.displaySummary),['2p × 1c · A4 · Colored','Short · Black & White']);
    const after=[6,5,7,7,5.25,0];
    assert.deepEqual(await getStock(),after);
    const res=await write('/transactions',sale,200);assert.equal(res.duplicate,true);
    assert.deepEqual(await getStock(),after);
    const updatedRows=rows.map(r=>r.size==='A4'?{...r,rates:{bw:2}}:r.size==='A3'?{...r,inventoryItemId:noStock.id}:r);
    const staleBinding=saleFor([line(document,'A3','color',1)]);
    const update=await write('/services/'+document.id,{...document,attributeGroups:makeDocumentGroups(updatedRows)},200,'PUT');
    await write('/transactions',staleBinding,409);
    const wrongCatalog={...update,attributeGroups:makeDocumentGroups(updatedRows.map(r=>r.size==='Long'?{...r,rates:{bw:1}}:r))};
    const wrongPrice=saleFor([line(wrongCatalog,'Long','bw',1)]);
    await write('/transactions',wrongPrice,409);
    await write('/inventory/'+noStock.id+'/archive',{reason:'Synthetic archive blocked by mapping'},409);
    await write('/transactions',saleFor([line(document,'A4','color',1)]),409);
    await write('/transactions',saleFor([line(update,'Long','bw',1),line(update,'A3','color',1)]),409);
    assert.deepEqual(await getStock(),after);
    assert.equal((await write('/transactions',sale,200)).transaction.totalAmount,20);
    assert.deepEqual(await getStock(),after);
    const ledger=new DatabaseSync(path.join(sandbox,'data','printshop-pos.db'),{readOnly:true});
    try{
      assert.equal(ledger.prepare('SELECT COUNT(*) AS n FROM transactions WHERE client_mutation_id=?').get(sale.clientMutationId).n,1);
    }finally{ledger.close();}
    const reviewInput={sku:document.sku,quantity:2,cashCentavos:10000,supportsDocumentSelection:true};
    const options=await write('/sync/sale-review',reviewInput,200);
    assert.equal(options.sale,undefined);
    assert.deepEqual(options.documentOptions.filter(o=>o.paperSize==='A4').map(o=>o.colorMode),['bw']);
    await write('/sync/sale-review',{...reviewInput,documentSelection:{paperSize:'A4',colorMode:'color'}},409);
    for(const row of updatedRows) for(const [colorMode,rate] of Object.entries(row.rates)){
      const quote=await write('/sync/sale-review',{...reviewInput,documentSelection:{paperSize:row.size,colorMode}},200);
      assert.equal(quote.sale.items[0].unitPrice,rate);
      assert.equal(quote.sale.totalAmount,2*rate);
    }
    assert.deepEqual(await getStock(),after);
    const {sale:paired}=await write('/sync/sale-review',{...reviewInput,documentSelection:{paperSize:'A4',colorMode:'bw'}},200);
    const batch={mutations:[{type:'CREATE_TRANSACTION',ownerId:paired.cashierId,clientMutationId:paired.clientMutationId,payload:paired}]};
    for(const status of ['applied','duplicate']){
      assert.equal((await write('/sync/batch',batch,200)).results[0].status,status);
      assert.deepEqual(await getStock(),[6,3,7,7,4.75,0]);
    }
    await write('/shifts/'+docShift.id+'/close',{actualCash:24},200);
  });
  await check('loyalty redemption is authoritative, atomic, replay-safe and refundable', async()=>{
    const loyaltyShift=await write('/shifts/start',{openingCash:0});
    const buyer=await write('/customers',{name:'Synthetic Loyalty Buyer'});
    const other=await write('/customers',{name:'Synthetic Loyalty Other'});
    const category=await write('/categories',{name:'Loyalty test'});
    const material=await write('/inventory',{name:'Synthetic Loyalty Stock',unit:'pc',quantityOnHand:8});
    const svc=await write('/services',{name:'Synthetic Loyalty Print',sku:'LOY-TST',categoryId:category.id,
      pricingMethod:'fixed',basePrice:20,consumables:[{inventoryItemId:material.id,quantityPerUnit:1}]});
    const sale=(qty,points=0,customerId=buyer.id)=>{
      const tax=DEFAULT_SETTINGS.taxAndCurrency;
      const config={quantity:qty,pages:1,copies:1,width:1,height:1,dimensionUnit:'ft',
        designFee:0,laborFee:0,isRush:false,notes:'',selectedAttributes:{}};
      const item={id:randomUUID(),serviceId:svc.id,config,...calculateServicePrice(svc,config,tax),discountType:'none',discountValue:0};
      Object.assign(item,calculateCartItemTotals(item,tax));
      const totals=calculateOrderTotals([item],'none',0,tax,points);
      return {id:randomUUID(),clientMutationId:randomUUID(),type:'sale',items:[item],...totals,
        ...(points ? {loyaltyPointsToRedeem:points} : {}),shiftId:loyaltyShift.id,customerId,cashierId:loyaltyShift.cashierId,
        orderDiscountType:'none',orderDiscountValue:0,amountPaid:totals.totalAmount,balanceDue:0,changeAmount:0,
        paymentStatus:'paid',payments:[{methodId:'cash',methodType:'cash',amount:totals.totalAmount,verificationStatus:'verified'}]};
    };
    const ledger=async()=>{
      const x=await state();
      return [x.customers.find(c=>c.id===buyer.id).loyaltyPoints,x.inventory.find(i=>i.id===material.id).quantityOnHand,
        x.shifts.find(q=>q.id===loyaltyShift.id).expectedCash];
    };
    const earned=(await write('/transactions',sale(2))).transaction;
    assert.deepEqual(await ledger(),[4,6,40]);
    await write('/transactions',sale(1,1,other.id),409);
    const p=sale(1,4);
    await write('/transactions',{...p,loyaltyPointsToRedeem:3},409);
    await write('/transactions',{...p,loyaltyPointsToRedeem:1.25},400);
    await write('/transactions',{...p,customerId:null},400);
    await write('/transactions',{...p,balanceDue:1,amountPaid:15,paymentStatus:'partial',payments:[{...p.payments[0],amount:15}]},400);
    await write('/transactions',sale(9,1),409);
    assert.deepEqual(await ledger(),[4,6,40]);
    const contenders=[p,sale(1,4)];
    const outcomes=await Promise.all(contenders.map(body=>request('/api/transactions',{method:'POST',auth:true,body})));
    assert.deepEqual(outcomes.map(o=>o.status).sort(),[201,409]);
    const winner=outcomes.findIndex(o=>o.status===201), accepted=outcomes[winner].body.transaction;
    assert.deepEqual(accepted.receiptSnapshot.loyalty,{redeemed:4,earned:1});
    assert.equal(accepted.totalAmount,16);
    assert.deepEqual(await ledger(),[1,5,56]);
    await stop();await start();
    const duplicate=await write('/transactions',contenders[winner],200);
    assert.equal(duplicate.duplicate,true);
    assert.deepEqual(duplicate.transaction.receiptSnapshot.loyalty,accepted.receiptSnapshot.loyalty);
    const queued={type:'CREATE_TRANSACTION',ownerId:accepted.cashierId,clientMutationId:accepted.clientMutationId,
      payload:{...contenders[winner],syncStatus:'pending_sync'}};
    const replay=(await write('/sync/batch',{mutations:[queued]},200)).results[0];
    assert.equal(replay.status,'duplicate',replay.error);
    await write('/transactions',{...contenders[winner],notes:'Different request'},409);
    assert.deepEqual(await ledger(),[1,5,56]);
    const refund='/transactions/'+accepted.id+'/refund';
    assert.equal((await write(refund,{reason:'Synthetic loyalty refund'},200)).paymentStatus,'refunded');
    await write(refund,{reason:'Duplicate loyalty refund'},409);
    assert.deepEqual(await ledger(),[4,5,40]); // Refund does not return material.
    const second=(await write('/transactions',sale(1,4))).transaction;
    await write('/transactions/'+earned.id+'/refund',{reason:'Refund earning sale after points spent'},200);
    assert.deepEqual(await ledger(),[-3,4,16]);
    await write('/transactions',sale(1,1),409);
    await write('/transactions/'+second.id+'/refund',{reason:'Refund redeemed sale'},200);
    assert.deepEqual(await ledger(),[0,4,0]); // No points manufactured by reverse ordering.
    await write('/shifts/'+loyaltyShift.id+'/close',{actualCash:0},200);
  });
  await check('manual job retries and operational history limits',async()=>{
    const jobPayload = {title:'Retry job',customerName:'Synthetic',totalAmount:15,clientMutationId:randomUUID()};
    const before=(await state()).printJobs.length;
    for(const totalAmount of [undefined,null,'15',true,0.001,1000000001]){
      await write('/print-jobs',{...jobPayload,totalAmount},400);
    }
    assert.equal((await state()).printJobs.length,before);
    jobPayload.totalAmount=15.01;
    const attempts = await Promise.all([1,2].map(()=>request('/api/print-jobs',{method:'POST',auth:true,body:jobPayload})));
    assert.deepEqual(attempts.map(a=>a.status).sort(),[200,201]);
    const job = attempts[0].body;
    assert.equal(job.id,attempts[1].body.id);
    assert.equal(job.totalAmount,15.01);
    assert.equal(job.remainingBalance,15.01);
    await write('/print-jobs',{...jobPayload,title:'Different job'},409);
    const active = await write('/shifts/start',{openingCash:1});
    const fixture = new DatabaseSync(path.join(sandbox,'data','printshop-pos.db'));
    try {
      fixture.exec(`WITH RECURSIVE n(i) AS (VALUES(1) UNION ALL SELECT i+1 FROM n WHERE i<201)
        INSERT INTO print_jobs(id,job_order_number,customer_name,title,production_status,payment_status,estimated_completion,deadline,created_at,updated_at)
        SELECT 'limit-job-'||i,'LIMIT-'||i,'Fixture','Completed job','completed','paid','','','2099','2099' FROM n;
        WITH RECURSIVE n(i) AS (VALUES(1) UNION ALL SELECT i+1 FROM n WHERE i<51)
        INSERT INTO cashier_shifts(id,cashier_id,cashier_name,status,started_at)
        SELECT 'limit-shift-'||i,'other','Fixture','closed','2099' FROM n`);
    } finally {fixture.close();}
    const snap = await state();
    assert.equal(snap.printJobs.filter(x=>x.id===job.id).length,1);
    assert.equal(snap.shifts.filter(x=>x.id===active.id).length,1);
    assert.equal(snap.printJobs.filter(x=>x.id.startsWith('limit-job-')).length,200);
    assert.equal(snap.shifts.filter(x=>x.id.startsWith('limit-shift-')).length,50);
  });
  await check('off-hours inventory events survive restart without mutating stock or duplicating acknowledgments',async()=>{
    const endpoint='/inventory/off-hours';
    verifyResponse(await request('/api'+endpoint),401);
    const fixturePassword=randomUUID();
    await write('/auth/users',{username:'acceptance-offhours-cashier',fullName:'Synthetic Off-hours Cashier',
      role:'cashier',password:fixturePassword});
    const cashier=verifyResponse(await request('/api/auth/login',{method:'POST',body:{
      username:'acceptance-offhours-cashier',password:fixturePassword,
    }}),200);
    const headers={Authorization:'Bearer '+cashier.token};
    verifyResponse(await request('/api'+endpoint,{headers}),403);
    verifyResponse(await request('/api'+endpoint+'/check',{headers,method:'POST',body:{}}),403);
    const read=async()=>verifyResponse(await request('/api'+endpoint,{auth:true}),200);
    const initial=await read();
    assert.equal(initial.settings.enabled,false);
    const item=await write('/inventory',{name:'Synthetic Off-hours Stock',unit:'pc',
      quantityOnHand:2,reorderLevel:9,minimumThreshold:4});
    assert.deepEqual((await write(endpoint+'/check',{},200)).events,[]);
    const now=new Intl.DateTimeFormat('en-GB',{timeZone:'Asia/Manila',hour:'2-digit',
      minute:'2-digit',hourCycle:'h23'}).format(new Date());
    const [opens,closes]=now.startsWith('23:')?['09:00','09:01']:['23:00','23:01'];
    await write(endpoint,{...initial.settings,enabled:true,closes:'08:00'},400,'PUT');
    const enabled=await write(endpoint,{...initial.settings,enabled:true,opens,closes},200,'PUT');
    await write(endpoint,{...initial.settings,enabled:false},409,'PUT');
    const events=x=>x.events.filter(e=>e.itemId===item.id);
    assert.equal(events(enabled).length,1);
    assert.equal(events(enabled)[0].available,2);
    assert.equal(events(enabled)[0].threshold,4);
    const first=events(enabled)[0], ack=endpoint+'/'+first.id+'/acknowledge';
    assert.deepEqual(events(await write(endpoint+'/check',{},200)),[first]);
    const acknowledged=events(await write(ack,{},200))[0];
    assert.ok(acknowledged.acknowledgedAt);
    assert.deepEqual(events(await write(ack,{},200)),[acknowledged]);
    await stop();await start();
    assert.deepEqual(events(await read()),[acknowledged]);
    const adjust=(movementType,quantityDelta)=>write('/inventory/'+item.id+'/adjust',{
      clientMutationId:randomUUID(),movementType,quantityDelta},200);
    await adjust('wastage',1);
    const lower=events(await write(endpoint+'/check',{},200));
    assert.equal(lower.length,2);
    assert.equal(lower[0].available,1);
    assert.equal(lower[0].acknowledgedAt,null);
    assert.deepEqual(events(await write(endpoint+'/check',{},200)),lower);
    await adjust('purchase',10);
    await adjust('wastage',9);
    const before=await state();
    // Startup scan runs without a browser or a manual check request.
    await stop();await start();
    const reopened=events(await read());
    assert.equal(reopened.length,3);
    assert.notEqual(reopened[0].epoch,first.epoch);
    assert.equal(reopened[0].available,2);
    const after=await state();
    for(const k of ['inventory','stockMovements','transactions','customers','shifts'])assert.deepEqual(after[k],before[k]);
    await write(endpoint,{...enabled.settings,enabled:false},200,'PUT');
    assert.deepEqual(events(await write(endpoint+'/check',{},200)),reopened);
  });
  await check('off-hours threshold equality and opt-in reminder survive a restart',async()=>{
    const endpoint='/inventory/off-hours';
    const read=async()=>verifyResponse(await request('/api'+endpoint,{auth:true}),200);
    const initial=(await read()).settings;
    const now=new Intl.DateTimeFormat('en-GB',{timeZone:'Asia/Manila',hour:'2-digit',
      minute:'2-digit',hourCycle:'h23'}).format(new Date());
    const [opens,closes]=now.startsWith('23:')?['09:00','09:01']:['23:00','23:01'];
    const item=await write('/inventory',{name:'Synthetic exact threshold',unit:'pc',
      quantityOnHand:6,reservedQuantity:2,reorderLevel:8,minimumThreshold:4});
    const events=x=>x.events.filter(e=>e.itemId===item.id);
    const strict=await write(endpoint,{...initial,enabled:true,opens,closes},200,'PUT');
    assert.equal(events(strict).length,0);
    for(const invalid of [{triggerMode:'bad'},{cooldownMinutes:4},{cooldownMinutes:'5'}]){
      await write(endpoint,{...strict.settings,...invalid},400,'PUT');
    }
    const repeat=await write(endpoint,{...strict.settings,triggerMode:'at_or_below_minimum',cooldownMinutes:5},200,'PUT');
    assert.equal(events(repeat).length,1);
    const first=events(repeat)[0];
    assert.equal(first.available,4);
    assert.deepEqual(events(await write(endpoint+'/check',{},200)),[first]);
    await write(endpoint+'/'+first.id+'/acknowledge',{},200);
    const before=await state();
    await stop();
    const fixture = new DatabaseSync(path.join(sandbox,'data','printshop-pos.db'));
    try {
      const row=fixture.prepare("SELECT value_json FROM app_settings WHERE key='off_hours_stock'").get();
      const snapshot=JSON.parse(row.value_json);
      snapshot.events.find(e=>e.id===first.id).recordedAt=new Date(Date.now()-6*60_000).toISOString();
      fixture.prepare("UPDATE app_settings SET value_json=? WHERE key='off_hours_stock'").run(JSON.stringify(snapshot));
    } finally {fixture.close();}
    await start();
    const restarted=await read();
    assert.equal(restarted.settings.cooldownMinutes,5);
    assert.equal(events(restarted).length,2);
    assert.equal(events(restarted)[0].epoch,first.epoch);
    assert.notEqual(events(restarted)[0].id,first.id);
    assert.equal(events(restarted)[0].acknowledgedAt,null);
    assert.ok(events(restarted)[1].acknowledgedAt);
    assert.deepEqual(events(await write(endpoint+'/check',{},200)),events(restarted));
    const after=await state();
    for(const key of ['inventory','stockMovements','transactions','customers','shifts'])
      assert.deepEqual(after[key],before[key],key);
    await write(endpoint,{...restarted.settings,enabled:false},200,'PUT');
  });
  await check('electronic split tender is booked only after confirmation',async()=>{
    const active=(await state()).shifts.find(s=>s.status==='open'&&s.openingCash===1);
    assert.ok(active);
    const group=await write('/categories',{name:'Synthetic tender category'});
    const material=await write('/inventory',{name:'Synthetic tender stock',unit:'pc',quantityOnHand:5});
    const item=await write('/services',{categoryId:group.id,sku:'TENDER-PROOF',
      name:'Synthetic tender print',basePrice:20,pricingMethod:'fixed',unitLabel:'pc',
      consumables:[{inventoryItemId:material.id,quantityPerUnit:1}]});
    const config={quantity:1,pages:1,copies:1,width:1,height:1,dimensionUnit:'in',
      designFee:0,laborFee:0,isRush:false,selectedAttributes:{}};
    const tax=DEFAULT_SETTINGS.taxAndCurrency;
    const line={id:randomUUID(),serviceId:item.id,serviceName:item.name,config,
      ...calculateServicePrice(item,config,tax),discountType:'none',discountValue:0};
    Object.assign(line,calculateCartItemTotals(line,tax));
    const totals=calculateOrderTotals([line],'none',0,tax);
    const electronic={methodId:'gcash',methodType:'ewallet',amount:15,
      referenceNumber:'SYNTHETIC-ONLY',verificationStatus:'pending_verification'};
    const guest=await write('/customers',{name:'Synthetic tender customer'});
    const sale={id:randomUUID(),clientMutationId:randomUUID(),type:'sale',items:[line],...totals,
      shiftId:active.id,cashierId:active.cashierId,customerId:guest.id,customerName:guest.name,
      orderDiscountType:'none',orderDiscountValue:0,amountPaid:20,balanceDue:0,
      changeAmount:0,paymentStatus:'paid',payments:[
        {methodId:'cash',methodType:'cash',amount:5,verificationStatus:'verified'},electronic]};
    const before=await state();
    assert.match((await write('/transactions',sale,409)).error,/Confirm payment received/);
    const sync=await write('/sync/batch',{mutations:[{type:'CREATE_TRANSACTION',ownerId:active.cashierId,
      clientMutationId:sale.clientMutationId,payload:sale}]},200);
    assert.match(sync.results[0].error,/Confirm payment received/);
    const rejected=await state();
    for(const key of ['transactions','shifts','customers','stockMovements','inventory'])
      assert.deepEqual(rejected[key],before[key],`No unconfirmed tender effects in ${key}`);
    const confirmed={...sale,payments:[sale.payments[0],{...electronic,verificationStatus:'verified'}]};
    const recorded=(await write('/transactions',confirmed)).transaction;
    assert.equal(recorded.amountPaid,20);
    assert.equal(recorded.payments[1].verificationStatus,'verified');
    assert.equal((await write('/transactions',confirmed,200)).duplicate,true);
    const after=await state();
    const ledger=after.shifts.find(s=>s.id===active.id);
    assert.equal(ledger.electronicSales,active.electronicSales+15);
    assert.equal(ledger.expectedCash,active.expectedCash+5);
    assert.equal(after.inventory.find(i=>i.id===material.id).quantityOnHand,4);
    assert.equal(after.customers.find(c=>c.id===guest.id).loyaltyPoints,2);
  });
  await check('automatic receipt assignment persists across concurrent creates and restart', async()=>{
    const before=await state();
    const orders=Array.from({length:4},()=>makeOrder('quotation',0));
    const created=await Promise.all(orders.map(order=>write('/transactions',order)));
    const numbers=created.map(result=>result.transaction.receiptNumber);
    assert.equal(new Set(numbers).size,orders.length);
    for (const number of numbers) assert.match(number,/^QT-\d{6}-[0-9A-F]{12}$/);
    const collision=await write('/transactions',makeOrder('quotation',0,{receiptNumber:numbers[0]}),409);
    assert.equal(collision.error,'Receipt number already exists.');
    await stop();await start();
    for (const [index,order] of orders.entries()) {
      const replay=await write('/transactions',order,200);
      assert.equal(replay.duplicate,true);
      assert.equal(replay.transaction.id,created[index].transaction.id);
      assert.equal(replay.transaction.receiptNumber,numbers[index]);
    }
    const after=await state();
    assert.equal(after.transactions.filter(tx=>numbers.includes(tx.receiptNumber)).length,orders.length);
    for (const key of ['inventory','stockMovements','customers','shifts']) assert.deepEqual(after[key],before[key]);
  });
  await check('logout revokes session',async()=>{verifyResponse(await request('/api/auth/logout',{method:'POST',auth:true}),200);verifyResponse(await request('/api/bootstrap',{auth:true}),401);});
  await stop();report.status='PASS';
 }catch(e){report.error=String(e.message);console.error(report.status,report.error);process.exitCode=1;}
 finally{if(child){if(child.exitCode===null&&child.signalCode===null&&!spawnFailed)child.kill('SIGKILL');await exitPromise;}if(sandbox)fs.rmSync(sandbox,{recursive:true,force:true,maxRetries:5,retryDelay:200});report.finishedAt=new Date().toISOString();const file=path.join(evidence,`acceptance-${randomUUID()}.json`);fs.writeFileSync(file,JSON.stringify(report,null,2),{flag:'wx'});console.log('Acceptance evidence:',file);}
}
if(process.argv[1]&&path.resolve(process.argv[1])===fileURLToPath(import.meta.url))await main();
