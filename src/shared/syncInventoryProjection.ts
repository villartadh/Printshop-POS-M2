/** Bounded read-only cross-platform inventory identity projection. */
export const MAX_SYNC_INVENTORY=1000;
function hundredths(value:unknown):number{
  if(typeof value!=='number'||!Number.isFinite(value)||value<0||value>1_000_000_000||Number(value.toFixed(2))!==value)
    throw new Error('Inventory quantity outside synchronization contract');
  const exact=Math.round(value*100);
  if(!Number.isSafeInteger(exact))throw new Error('Inventory quantity outside synchronization contract');
  return exact;
}
function printable(value:unknown,limit:number):value is string{
  return typeof value==='string'&&value.trim().length>0&&value.length<=limit&&!/[\u0000-\u001f\u007f]/.test(value);
}
export function projectSyncInventory(rows:ReadonlyArray<Record<string,unknown>>,ownerId:string,serverTime:string){
  if(!/^[!-~]{1,200}$/.test(ownerId)||rows.length>MAX_SYNC_INVENTORY||!Number.isFinite(Date.parse(serverTime)))
    throw new Error('Inventory synchronization snapshot unavailable');
  const seen=new Set<string>();
  const items=rows.map(row=>{
    const {id,name,unit}=row;
    if(typeof id!=='string'||!/^[!-~]{1,200}$/.test(id)||seen.has(id)||!printable(name,200)||!printable(unit,80))
      throw new Error('Inventory identity outside synchronization contract');
    seen.add(id);
    const onHandHundredths=hundredths(row.quantity_on_hand),reservedHundredths=hundredths(row.reserved_quantity);
    if(reservedHundredths>onHandHundredths)throw new Error('Inventory reservation outside synchronization contract');
    return {id,name,unit,onHandHundredths,reservedHundredths};
  });
  return {ownerId,serverTime,items};
}

/** Minimal authenticated customer directory. No contacts, notes or financial balances. */
export const MAX_SYNC_CUSTOMERS=1000;
export function projectSyncCustomers(rows:ReadonlyArray<Record<string,unknown>>,ownerId:string,serverTime:string){
  if(!/^[!-~]{1,200}$/.test(ownerId)||rows.length>MAX_SYNC_CUSTOMERS||!Number.isFinite(Date.parse(serverTime)))
    throw new Error('Customer synchronization snapshot unavailable');
  const seen=new Set<string>();
  const customers=rows.map(({id,name})=>{
    if(typeof id!=='string'||!/^[!-~]{1,200}$/.test(id)||seen.has(id)||!printable(name,200))
      throw new Error('Customer identity outside synchronization contract');
    seen.add(id);return {id,name};
  });
  return {ownerId,serverTime,customers};
}
