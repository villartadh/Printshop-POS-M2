import { test } from 'node:test';
import assert from 'node:assert/strict';
import { DatabaseSync } from 'node:sqlite';
import { mkdtempSync,rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { randomUUID } from 'node:crypto';
import { createSyncedCustomer, CUSTOMER_REQUEST_SCHEMA } from '../src/server/syncCustomerCreation.ts';

function adapter(raw) {
  return {prepare:sql=>raw.prepare(sql),transaction:fn=>({immediate(){raw.exec('BEGIN IMMEDIATE');try{const result=fn();raw.exec('COMMIT');return result;}catch(e){raw.exec('ROLLBACK');throw e;}}})};
}
test('customer creation exact replay, actor isolation, altered payload and restart',()=>{
  const dir=mkdtempSync(join(tmpdir(),'sync-customer-')); const file=join(dir,'test.db');
  let raw=new DatabaseSync(file);
  try {
    raw.exec("PRAGMA foreign_keys=ON; CREATE TABLE customers(id TEXT PRIMARY KEY,name TEXT NOT NULL,created_at TEXT NOT NULL,outstanding_balance REAL NOT NULL DEFAULT 0,total_spent REAL NOT NULL DEFAULT 0);"+CUSTOMER_REQUEST_SCHEMA);
    const request={clientMutationId:randomUUID(),name:' Synthetic Customer '};
    const first=createSyncedCustomer(adapter(raw),'cashier-a',request);
    assert.equal(first.status,'applied');assert.equal(first.customer.name,'Synthetic Customer');
    raw.close();raw=new DatabaseSync(file);raw.exec('PRAGMA foreign_keys=ON');
    const retry=createSyncedCustomer(adapter(raw),'cashier-a',request);
    assert.deepEqual(retry,{...first,status:'duplicate'});
    assert.throws(()=>createSyncedCustomer(adapter(raw),'cashier-b',request),{statusCode:409});
    assert.throws(()=>createSyncedCustomer(adapter(raw),'cashier-a',{...request,name:'Changed'}),{statusCode:409});
    assert.throws(()=>createSyncedCustomer(adapter(raw),'cashier-a',{...request,outstandingBalance:1}),{statusCode:400});
    assert.equal(raw.prepare('SELECT count(*) n FROM customers').get().n,1);
    assert.equal(raw.prepare('SELECT outstanding_balance FROM customers').get().outstanding_balance,0);
    raw.exec("CREATE TRIGGER fail_request BEFORE INSERT ON customer_creation_requests BEGIN SELECT RAISE(ABORT,'injected failure'); END;");
    assert.throws(()=>createSyncedCustomer(adapter(raw),'cashier-a',{clientMutationId:randomUUID(),name:'Rollback'}));
    assert.equal(raw.prepare('SELECT count(*) n FROM customers').get().n,1);
  } finally {raw.close();rmSync(dir,{recursive:true,force:true});}
});
