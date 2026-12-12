import type {InventoryItem} from '../types/inventory.ts';
import {buildInventoryAlerts,extractSupplierInfo,getSuggestedRestockQuantity} from './inventoryModel.ts';
export type ReorderScope='critical'|'all';
export function reorderRows(items:InventoryItem[],scope:ReorderScope='all', supplierName?:string){
  const supplierKey = supplierName?.trim().toLowerCase();
  const eligible = supplierKey === undefined ? items : items.filter(item =>
    !item.archivedAt && extractSupplierInfo(item).name.trim().toLowerCase() === supplierKey);
  return buildInventoryAlerts(eligible).filter(a=>scope==='all'||a.severity!=='reorder').map(a=>{
    const supplier=extractSupplierInfo(a.item);
    const quantity=getSuggestedRestockQuantity(a.item);
    return {...a,supplier,quantity,estimatedCost:Number((quantity*a.item.unitCost).toFixed(2))};
  });
}
export type ReorderRow=ReturnType<typeof reorderRows>[number];
export function validOrderQuantity(n:number){return Number.isFinite(n)&&n>=0&&n<=1e9&&Math.abs(n-Number(n.toFixed(2)))<1e-9;}
export function groupReorderRows(rows:ReorderRow[]){
  const groups=new Map<string,{supplier:string;contact:string;rows:ReorderRow[]}>();
  for(const row of rows){
    const supplier=row.supplier.name||'Unassigned supplier',contact=row.supplier.contact||'';
    const key=JSON.stringify([supplier,contact]);
    if(!groups.has(key))groups.set(key,{supplier,contact,rows:[]});
    groups.get(key)!.rows.push(row);
  }
  return [...groups.values()].sort((a,b)=>a.supplier.localeCompare(b.supplier)||a.contact.localeCompare(b.contact));
}
// Prevent untrusted catalog text from being interpreted as spreadsheet formulas.
export function procurementCsvCell(value:string|number):string|number{
  return typeof value==='string'&&/^[\s\uFEFF]*[=+@-]|^[\t\r\n]/.test(value)?"'"+value:value;
}

export interface SupplierOrderQuote { currency:string; unitMinor:number }

export function quotedPriceMinor(input:unknown): number | null {
  if (typeof input!=='string') return null;
  const match=/^(\d{1,10})(?:\.(\d{1,2}))?$/.exec(input.trim());
  if (!match) return null;
  const amount=Number(match[1])*100+Number((match[2]??'').padEnd(2,'0'));
  return amount>0&&amount<=100_000_000_000?amount:null;
}

export function validSupplierOrderQuote(value:unknown): value is SupplierOrderQuote {
  if (!value||typeof value!=='object'||Array.isArray(value)) return false;
  const {currency,unitMinor}=value as Partial<SupplierOrderQuote>;
  return typeof currency==='string'&&/^[A-Z]{3}$/.test(currency)&&typeof unitMinor==='number'&&
    Number.isSafeInteger(unitMinor)&&unitMinor>0&&unitMinor<=100_000_000_000;
}
