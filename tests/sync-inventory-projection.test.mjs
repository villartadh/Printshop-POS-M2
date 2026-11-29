import {test} from 'node:test';
import assert from 'node:assert/strict';
import {projectSyncInventory,MAX_SYNC_INVENTORY} from '../src/shared/syncInventoryProjection.ts';
const row={id:'inv-1',name:'Paper',unit:'sheet',quantity_on_hand:12.34,reserved_quantity:2.01};
const time='2026-11-29T00:00:00.000Z';
test('minimal authoritative inventory identity and exact hundredths',()=>{
  assert.deepEqual(projectSyncInventory([{...row,supplier:'private',sku:'not-the-id'}],'owner',time),
    {ownerId:'owner',serverTime:time,items:[{id:'inv-1',name:'Paper',unit:'sheet',onHandHundredths:1234,reservedHundredths:201}]});
  assert.deepEqual(projectSyncInventory([],'owner',time).items,[]);
  assert.equal(projectSyncInventory([{...row,quantity_on_hand:1e9,reserved_quantity:0}],'owner',time).items[0].onHandHundredths,1e11);
});
test('reject invalid identities, quantities, reservations and oversize',()=>{
  for(const patch of [{id:''},{id:'has space'},{name:''},{unit:' '},{name:'bad\nname'},{quantity_on_hand:1.001},{quantity_on_hand:Infinity},{quantity_on_hand:-1},{quantity_on_hand:'12'},{reserved_quantity:13}])
    assert.throws(()=>projectSyncInventory([{...row,...patch}],'owner',time));
  assert.throws(()=>projectSyncInventory([row,row],'owner',time));
  assert.throws(()=>projectSyncInventory([row],'bad owner',time));
  assert.throws(()=>projectSyncInventory([row],'owner','bad'));
  assert.throws(()=>projectSyncInventory(Array.from({length:MAX_SYNC_INVENTORY+1},(_,i)=>({...row,id:'inv-'+i})),'owner',time));
});
