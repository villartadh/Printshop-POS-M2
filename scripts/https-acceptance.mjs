import { makeDocumentGroups } from '../src/shared/documentPrinting.ts';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import https from 'node:https';
import os from 'node:os';
import path from 'node:path';
import {randomUUID} from 'node:crypto';
import {execFileSync,spawn} from 'node:child_process';
import {setTimeout as delay} from 'node:timers/promises';
import {acceptanceEnv,assertInstance,freePort} from './acceptance.mjs';

const work = await fs.mkdtemp(path.join(os.tmpdir(),'pos-https-acceptance-'));
let server;
try {
  const root = path.resolve(import.meta.dirname,'..');
  await fs.cp(path.join(root,'dist'),path.join(work,'dist'),{recursive:true});
  const key = path.join(work,'localhost.key'), cert = path.join(work,'localhost.crt');
  execFileSync('openssl',['req','-x509','-newkey','rsa:2048','-nodes','-days','1',
    '-subj','/CN=127.0.0.1','-addext','subjectAltName=IP:127.0.0.1,DNS:localhost','-keyout',key,'-out',cert],{stdio:'ignore'});
  const ca = await fs.readFile(cert);
  const httpPort = await freePort();
  let tlsPort;
  do {tlsPort=await freePort();} while(tlsPort===httpPort);
  const local = 'http://127.0.0.1:'+httpPort, origin = 'https://127.0.0.1:'+tlsPort;
  const instance = randomUUID();
  const startServer = () => spawn(process.execPath,[path.join(root,'scripts/start.ts')],{
    cwd:work,env:{...acceptanceEnv(httpPort,instance),POS_HTTPS_ORIGIN:origin,POS_HTTPS_BIND:'127.0.0.1',
      POS_HTTPS_CERT:cert,POS_HTTPS_KEY:key},stdio:'ignore'
  });
  server = startServer();
  const request = (url,{body,headers={},discardBody=false}={})=>new Promise((resolve,reject)=>{
    const request = https.request(origin+url,{
      ca, servername:'localhost', method:body ? 'POST' : 'GET',
      headers:{...(body ? {'Content-Type':'application/json'} : {}),...headers},
      timeout:3000
    },response=>{
      if(discardBody){response.resume();response.once('end',()=>resolve({status:response.statusCode}));return;}
      let payload='';
      response.setEncoding('utf8').on('data',chunk=>payload+=chunk);
      response.on('end',()=>resolve({status:response.statusCode,payload:JSON.parse(payload)}));
    });
    request.on('error',reject).on('timeout',()=>request.destroy(new Error('HTTPS request timeout')));
    request.end(body ? JSON.stringify(body) : undefined);
  });
  async function waitForServer() {
    let health;
    for(let i=0;i<60 && server.exitCode===null && server.signalCode===null;i++){
      try {health=await request('/api/health');break;} catch {await delay(100);}
    }
    assert.equal(health?.status,200);
    assertInstance(health.payload,instance);
  }
  await waitForServer();
  async function restartServer() {
    const previous=server;
    const stopped=new Promise((resolve)=>previous.once('exit',resolve));
    const force=setTimeout(()=>previous.kill('SIGKILL'),5000);
    try { if(previous.exitCode===null&&previous.signalCode===null){previous.kill();await stopped;} }
    finally {clearTimeout(force);}
    server=startServer();
    await waitForServer();
  }
  assert.equal((await request('/api/health',{headers:{Host:'bad.invalid'}})).status,403);
  assert.equal((await request('/api/health',{headers:{Origin:'https://bad.invalid'}})).status,403);
  const credentials = {username:'tls-acceptance',fullName:'Synthetic TLS',password:randomUUID()};
  assert.equal((await request('/api/auth/setup-admin',{body:credentials})).status,403);
  assert.equal((await request('/api/auth/pin-login',{body:{pin:'0123'}})).status,403);
  assert.deepEqual((await request('/api/auth/status')).payload,{needsSetup:false,quickUsers:[]});
  assert.equal((await request('/api/bootstrap')).status,401);
  const setup = await fetch(local+'/api/auth/setup-admin',{method:'POST',
    headers:{'Content-Type':'application/json'},body:JSON.stringify(credentials)});
  assert.equal(setup.status,201);
  const session = await request('/api/auth/login',{body:credentials,headers:{Origin:origin}});
  assert.equal(session.status,200);
  const bootstrap = await request('/api/bootstrap',{headers:{Authorization:'Bearer '+session.payload.token}});
  assert.equal(bootstrap.status,200);
  assert.deepEqual(bootstrap.payload.transactions,[]);
  assert.equal((await fetch(local+'/api/health',{headers:{Origin:origin}})).status,403);
  // Exercise the actual native Java protocol against the same disposable desktop server.
  // The temporary JVM truststore contains only this synthetic server certificate.
  const created=await request('/api/inventory',{body:{name:'Synthetic Native Paper',unit:'sheet',quantityOnHand:20,unitCost:1},headers:{Authorization:'Bearer '+session.payload.token}});
  assert.equal(created.status,201);
  const customerFixtures=[];
  for(const name of ['Synthetic HTTPS Customer A','Synthetic HTTPS Customer B']){
    const response=await request('/api/customers',{body:{name,phone:'synthetic-private-phone',email:'synthetic@example.invalid',notes:'synthetic-private-note'},headers:{Authorization:'Bearer '+session.payload.token}});
    assert.equal(response.status,201);
    customerFixtures.push({id:response.payload.id,name});
  }
  assert.equal((await request('/api/sync/customers')).status,401);
  const directory=await request('/api/sync/customers',{headers:{Authorization:'Bearer '+session.payload.token}});
  assert.equal(directory.status,200);
  assert.deepEqual(directory.payload.customers,[...customerFixtures].sort((a,b)=>a.id.localeCompare(b.id)));
  const authHeaders={Authorization:'Bearer '+session.payload.token};
  const salePost=async(url,body,status=201)=>{
    const reply=await request('/api/'+url,{headers:authHeaders,body});
    assert.equal(reply.status,status,url);return reply.payload;
  };
  const shift=await salePost('shifts/start',{openingCash:100});
  const paper=await salePost('inventory',{name:'Synthetic A4 Bondpaper',itemType:'consumable',unit:'sheet',quantityOnHand:10,unitCost:1});
  const category=await salePost('categories',{name:'Synthetic checkout services'});
  await salePost('services',{categoryId:category.id,sku:'PAIR-PRINT',name:'Paired print',basePrice:10,pricingMethod:'fixed',
    consumables:[{inventoryItemId:paper.id,quantityPerUnit:1}]});
  await salePost('services',{categoryId:category.id,sku:'PAIR-DOC',name:'Paired document',basePrice:0,
    pricingMethod:'per_page',unitLabel:'page',requiresConfiguration:true,allowPagesAndCopies:true,allowCustomDimensions:false,
    consumables:[],attributeGroups:makeDocumentGroups([{size:'A4',inventoryItemId:paper.id,rates:{bw:4,color:7.25}}])});
  const reviewInput={sku:'PAIR-PRINT',quantity:2,cashCentavos:750,customerId:customerFixtures[0].id};
  assert.equal((await request('/api/sync/sale-review',{body:reviewInput})).status,401);
  await salePost('sync/sale-review',{...reviewInput,customerId:null},400);
  const preview=await salePost('sync/sale-review',reviewInput,200);
  assert.equal(preview.sale.totalAmount,20);assert.equal(preview.sale.balanceDue,12.5);
  assert.equal((await request('/api/bootstrap',{headers:authHeaders})).payload.transactions.length,0);
  const classes=path.join(work,'native-classes'), trust=path.join(work,'native-trust.p12');
  await fs.mkdir(classes);
  execFileSync('keytool',['-importcert','-noprompt','-alias','synthetic-pos','-file',cert,
    '-keystore',trust,'-storetype','PKCS12','-storepass','synthetic-only'],{stdio:'ignore'});
  const javaRoot=path.join(root,'android-native/app/src/main/java/ph/printshop/pos');
  const protocol=['SyncOriginPolicy','SyncLoginExchange','SyncLoginDecoder','SyncSessionExchange','SyncCustomerRequest','SyncHttpsTransport','SyncAckDecoder','SyncBatchPolicy','SyncRequestEncoder','SyncInventorySnapshot','HostedPilotProtocol'];
  execFileSync('javac',['-d',classes,...protocol.map(name=>path.join(javaRoot,name+'.java')),
    path.join(root,'android-native/tests/SyncDesktopHttpsAcceptance.java')],{stdio:'inherit'});
  await new Promise((resolve,reject)=>{
    const client=spawn('java',['-Djavax.net.ssl.trustStore='+trust,'-Djavax.net.ssl.trustStorePassword=synthetic-only',
      '-cp',classes,'ph.printshop.pos.SyncDesktopHttpsAcceptance',origin,created.payload.id,...customerFixtures.map(c=>c.id)],{
      env:{...process.env,POS_SYNTHETIC_USER:credentials.username,POS_SYNTHETIC_PASSWORD:credentials.password},stdio:'inherit'
    });
    const kill=setTimeout(()=>client.kill(),60000);
    client.once('error',e=>{clearTimeout(kill);reject(e);});
    client.once('exit',(code,signal)=>{clearTimeout(kill);if(code===0)resolve();else reject(new Error('Native HTTPS acceptance failed: '+(signal||code)));});
  });
  const finalInventory=await request('/api/inventory',{headers:{Authorization:'Bearer '+session.payload.token}});
  assert.equal(finalInventory.status,200);
  assert.equal(finalInventory.payload.items.find(i=>i.id===created.payload.id).quantityOnHand,21.25);
  const applied=finalInventory.payload.stockMovements.filter(m=>m.inventoryItemId===created.payload.id&&m.movementType==='adjustment');
  assert.equal(applied.length,1);
  assert.equal(applied[0].quantityDelta,1.25);
  assert.equal(applied[0].note,'Synthetic native stock adjustment');
  if(process.env.POS_INSTALLED_ANDROID==='1'){
    const androidItem=await request('/api/inventory',{body:{name:'Synthetic Installed Android Paper',unit:'sheet',quantityOnHand:20,unitCost:1},headers:{Authorization:'Bearer '+session.payload.token}});
    assert.equal(androidItem.status,201);
    const port='tcp:'+tlsPort;
    execFileSync('adb',['reverse',port,port],{stdio:'ignore'});
    try{
      const instrumentArgs=['shell','am','instrument','-w','-r','-e','installed_sync','1','-e','sync_origin',origin,
        '-e','sync_item',androidItem.payload.id,'-e','sync_customer_a',customerFixtures[0].id,'-e','sync_customer_b',customerFixtures[1].id,'-e','sync_cert',ca.toString('base64'),'-e','sync_user',credentials.username,
         '-e','sync_password',credentials.password];
      const instrument=(extra=[])=>new Promise((resolve,reject)=>{
        const args=[...instrumentArgs,...extra,'ph.printshop.pos.preview.test/ph.printshop.pos.NativeQuoteSmoke'];
        const client=spawn('adb',args,{stdio:['ignore','pipe','ignore']});
        let evidence='';
        const kill=setTimeout(()=>client.kill(),120000);
        client.stdout.setEncoding('utf8').on('data',chunk=>{evidence+=chunk;if(evidence.length>100000)client.kill();});
        client.once('error',()=>{clearTimeout(kill);reject(new Error('Installed Android invocation failed'));});
        client.once('exit',(code,signal)=>{clearTimeout(kill);if(code===0)resolve(evidence);else reject(new Error('Installed Android failed: '+(signal||code)));});
      });
      const output=await instrument();
      // Do not print instrumentation invocation arguments or unrestricted log output.
      assert.ok(output.includes('NATIVE_INSTALLED_DESKTOP_HTTPS_PASS')&&!output.includes('NATIVE_INSTALLED_DESKTOP_HTTPS_FAIL')&&output.includes('NATIVE_INSTALLED_CUSTOMER_DIRECTORY_PASS')&&output.includes('NATIVE_INSTALLED_CUSTOMER_CREATION_PASS')&&output.includes('NATIVE_INSTALLED_OPERATOR_SYNC_UI_PASS')&&/INSTRUMENTATION_CODE: -1(?:\r?\n|$)/.test(output),'Installed Android HTTPS marker missing');
      const actual=await request('/api/inventory',{headers:{Authorization:'Bearer '+session.payload.token}});
      assert.equal(actual.status,200);
      assert.equal(actual.payload.items.find(i=>i.id===androidItem.payload.id).quantityOnHand,22);
      const movements=actual.payload.stockMovements.filter(m=>m.inventoryItemId===androidItem.payload.id&&m.movementType==='adjustment');
      assert.equal(movements.length,4);
      assert.equal(movements.filter(m=>m.quantityDelta===1.25&&m.note==='Synthetic installed Android stock adjustment').length,1);
      assert.equal(movements.filter(m=>m.quantityDelta===0.75&&m.note==='Synthetic operator UI adjustment').length,1);
      assert.equal(movements.filter(m=>m.quantityDelta===-1&&m.note==='Synthetic competing desktop adjustment').length,1);
      assert.equal(movements.filter(m=>m.quantityDelta===1&&m.note==='Synthetic fresh replacement adjustment').length,1);
      assert.equal(movements.filter(m=>m.note==='Synthetic operator rejected stock change').length,0);
      const finalCustomers=await request('/api/sync/customers',{headers:{Authorization:'Bearer '+session.payload.token}});
      assert.equal(finalCustomers.status,200);
      for(const name of ['Synthetic Android customer creation','Synthetic Android recovered customer'])
        assert.equal(finalCustomers.payload.customers.filter(c=>c.name===name).length,1);
      const ledger=(await request('/api/bootstrap',{headers:authHeaders})).payload;
      assert.equal(ledger.transactions.length,1);
      const [sale]=ledger.transactions;
      assert.equal(sale.customerId,customerFixtures[0].id);
      assert.equal(sale.amountPaid,13.75);assert.equal(sale.balanceDue,6.25);
      assert.equal(ledger.customers.find(c=>c.id===sale.customerId).outstandingBalance,6.25);
      assert.equal(ledger.shifts.find(s=>s.id===shift.id).expectedCash,113.75);
      assert.equal(ledger.inventory.find(i=>i.id===paper.id).quantityOnHand,8);
      assert.equal(ledger.stockMovements.filter(m=>m.inventoryItemId===paper.id&&m.movementType==='sale_deduction').length,1);
      const endpoint='/api/sync/customers/'+sale.customerId+'/receivable';
      assert.equal((await request(endpoint)).status,401);
      const outstanding=await request(endpoint,{headers:authHeaders});
      assert.equal(outstanding.status,200);
      assert.deepEqual(Object.keys(outstanding.payload).sort(),['customerId','outstandingCentavos','ownerId']);
      assert.equal(outstanding.payload.customerId,sale.customerId);
      assert.equal(outstanding.payload.outstandingCentavos,625);
      assert.equal((await request('/api/sync/customers/synthetic-unknown/receivable',{headers:authHeaders})).status,404);
      // Exercise the existing payment endpoint over the same trusted HTTPS transport.
      // The installed device collection already reconciled above. Separately drop this server fixture reply.
      const collectionPath='/api/customers/'+sale.customerId+'/pay-balance';
      const originalPayment={amount:2.25,clientMutationId:randomUUID()};
      assert.equal((await request(collectionPath,{body:originalPayment})).status,401);
      // Observe transport status only; an operator recovering from response loss has no acknowledgment bytes.
      assert.equal((await request(collectionPath,{body:originalPayment,headers:authHeaders,discardBody:true})).status,200);
      assert.equal((await request(endpoint,{headers:authHeaders})).payload.outstandingCentavos,400);
      await restartServer();
      const recoveredLogin=await request('/api/auth/login',{body:credentials,headers:{Origin:origin}});
      assert.equal(recoveredLogin.status,200);
      const recoveredAuth={Authorization:'Bearer '+recoveredLogin.payload.token};
      const retry=await request(collectionPath,{body:originalPayment,headers:recoveredAuth});
      assert.equal(retry.status,200);
      assert.deepEqual(retry.payload,{id:sale.customerId,clientMutationId:originalPayment.clientMutationId,
        amount:2.25,outstandingBalance:4,duplicate:true});
      assert.equal((await request(collectionPath,{body:{...originalPayment,amount:2.5},headers:recoveredAuth})).status,409);
      assert.equal((await request('/api/customers/'+customerFixtures[1].id+'/pay-balance',
        {body:originalPayment,headers:recoveredAuth})).status,409);
      const recoveredState=(await request('/api/bootstrap',{headers:recoveredAuth})).payload;
      assert.equal(recoveredState.transactions.length,1);
      assert.equal(recoveredState.transactions[0].amountPaid,16);
      assert.equal(recoveredState.transactions[0].balanceDue,4);
      assert.equal(recoveredState.shifts.find(s=>s.id===shift.id).expectedCash,116);
      assert.equal(recoveredState.inventory.find(i=>i.id===paper.id).quantityOnHand,8);
      assert.equal((await request(endpoint,{headers:recoveredAuth})).payload.outstandingCentavos,400);
      async function collectionPhase(phase){
        const output=await instrument(['-e','collection_restart_phase',phase]);
        const matches=[...output.matchAll(/NATIVE_COLLECTION_RESTART_PHASE: (prepare|recover) pid=([1-9][0-9]*) digest=([0-9a-f]{64})(?:\r?\n|$)/g)];
        assert.ok(!output.includes('NATIVE_INSTALLED_DESKTOP_HTTPS_FAIL')&&/INSTRUMENTATION_CODE: -1(?:\r?\n|$)/.test(output),
          'Installed collection restart phase did not finish successfully: '+phase);
        assert.ok(matches.length===1&&matches[0][1]===phase,'Installed collection restart phase evidence missing: '+phase);
        return {pid:matches[0][2],digest:matches[0][3]};
      }
      function verifyDocumentLedger(snapshot){
        assert.equal(snapshot.transactions.length,2);
        const document=snapshot.transactions.find(tx=>tx.items[0].sku==='PAIR-DOC');
        assert.ok(document);
        assert.equal(document.totalAmount,14.5);
        assert.equal(document.amountPaid,14.5);
        assert.equal(document.changeAmount,5.5);
        assert.equal(document.balanceDue,0);
        assert.equal(document.items.length,1);
        const [item]=document.items;
        assert.equal(item.config.pages,2);
        assert.deepEqual(item.config.selectedAttributes,{paperSize:'A4',colorMode:'color'});
        assert.deepEqual(item.consumables,[{inventoryItemId:paper.id,quantityPerUnit:1}]);
        assert.equal(snapshot.inventory.find(i=>i.id===paper.id).quantityOnHand,6);
        assert.equal(snapshot.stockMovements.filter(m=>m.inventoryItemId===paper.id&&m.movementType==='sale_deduction').length,2);
        return document;
      }
      const displaced=await collectionPhase('prepare');
      const preparedLedger=(await request('/api/bootstrap',{headers:recoveredAuth})).payload;
      const preparedDocument=verifyDocumentLedger(preparedLedger);
      assert.equal(preparedLedger.shifts.find(s=>s.id===shift.id).expectedCash,131.25);
      assert.equal((await request(endpoint,{headers:recoveredAuth})).payload.outstandingCentavos,325);
      execFileSync('adb',['shell','am','force-stop','ph.printshop.pos.preview'],{timeout:10000,stdio:'ignore'});
      await restartServer();
      const secondLogin=await request('/api/auth/login',{body:credentials,headers:{Origin:origin}});
      assert.equal(secondLogin.status,200);
      const secondAuth={Authorization:'Bearer '+secondLogin.payload.token};
      const desktopCollection=await request(collectionPath,{headers:secondAuth,body:{amount:0.5,clientMutationId:randomUUID()}});
      assert.equal(desktopCollection.status,200);
      assert.equal(desktopCollection.payload.duplicate,false);
      assert.equal(desktopCollection.payload.outstandingBalance,2.75);
      const restored=await collectionPhase('recover');
      assert.notEqual(displaced.pid,restored.pid,'Android process did not restart');
      assert.equal(displaced.digest,restored.digest,'Android restarted with different request bytes');
      const finalLedger=(await request('/api/bootstrap',{headers:secondAuth})).payload;
      const recoveredDocument=verifyDocumentLedger(finalLedger);
      assert.equal(recoveredDocument.id,preparedDocument.id);
      assert.equal(recoveredDocument.receiptNumber,preparedDocument.receiptNumber);
      const creditSale=finalLedger.transactions.find(tx=>tx.id===sale.id);
      assert.equal(creditSale.amountPaid,17.25);
      assert.equal(creditSale.balanceDue,2.75);
      assert.equal(finalLedger.shifts.find(s=>s.id===shift.id).expectedCash,131.75);
      assert.equal((await request(endpoint,{headers:secondAuth})).payload.outstandingCentavos,275);
      console.log('NATIVE_DOCUMENT_SALE_RESTART_PASS: lost confirmation recovered with one receipt, one deduction and one cash posting');
      console.log('NATIVE_BIDIRECTIONAL_COLLECTION_RESTART_PASS: Android process and desktop server restarted; exact retry and desktop balance refresh reconciled');
      console.log('NATIVE_ANDROID_COLLECTION_PASS: installed cash collection replayed after reopening, with one desktop ledger effect');
      console.log('HTTPS_COLLECTION_RESTART_PASS: original request applied once and duplicate retry survived server restart');
      console.log('NATIVE_PAIRED_SALE_PASS: Android repeated the exact sale after reopening, with one stock deduction despite replay');
      console.log('NATIVE_INSTALLED_CUSTOMER_CREATION_PASS: actual UI creation and exact durable retry');
      console.log('NATIVE_INSTALLED_CUSTOMER_DIRECTORY_PASS: authenticated customer names, navigation and disconnect clearing');
      console.log('NATIVE_INSTALLED_OPERATOR_SYNC_UI_PASS: actual pairing, cancel, local save, explicit send, durable acknowledgment, rejection, review, closure and fresh replacement');
      console.log('NATIVE_INSTALLED_DESKTOP_HTTPS_PASS: real desktop stock and installed SQLite acknowledgment verified');
    }finally{execFileSync('adb',['reverse','--remove',port],{stdio:'ignore'});}
  }
  console.log('NATIVE_DESKTOP_HTTPS_PASS: actual Java login, inventory, applied adjustment, lost acknowledgment, duplicate retry, conflict and stale session checks');
  console.log('PASS trusted HTTPS, exact Host/Origin, local-only setup and PIN, password login, anonymous denial and loopback isolation');
} finally {
  if(server && server.exitCode===null && server.signalCode===null){
    const exit=new Promise(resolve=>server.once('exit',resolve));
    server.kill();
    await exit;
  }
  await fs.rm(work,{recursive:true,force:true});
}
