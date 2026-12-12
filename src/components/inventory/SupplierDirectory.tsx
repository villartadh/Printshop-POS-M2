import { SupplierDocuments } from './SupplierDocuments.tsx';
import React, { useMemo, useState } from 'react';
import { extractSupplierInfo, isLowStockItem } from '../../shared/inventoryModel.ts';
import type { InventoryItem } from '../../types/inventory.ts';
import { SupplierComparison } from './SupplierComparison.tsx';
import { ReorderRequestModal } from './ReorderRequestModal.tsx';
import { Button, Input } from '../ui/Primitives.tsx';
import { Modal } from '../ui/Overlays.tsx';

interface Props {
  items: InventoryItem[];
  onClose: () => void;
  onSelect: (id: string) => void;
  workspace?: boolean;
  onOrders?: () => void;
  onImport?: () => void;
}

export function SupplierDirectory({ items, onClose, onSelect, workspace, onOrders, onImport }: Props) {
  const [documentSupplier,setDocumentSupplier] = useState<string|null>(null);
  const [comparing, setComparing] = useState(false);
  const [search, setSearch] = useState('');
  const [reorderSupplier, setReorderSupplier] = useState<string | null>(null);
  const directory = useMemo(() => {
    const groups = new Map<string, { name: string; materials: InventoryItem[] }>();
    for (const item of items) {
      const name = extractSupplierInfo(item).name.trim();
      if (!name || item.archivedAt) continue;
      const key = name.toLowerCase();
      const group = groups.get(key) ?? { name, materials: [] };
      group.materials.push(item);
      groups.set(key, group);
    }
    return Array.from(groups.values()).sort((a, b) => a.name.localeCompare(b.name));
  }, [items]);
  const query = search.trim().toLowerCase();
  const sections = directory.flatMap(({ name, materials }) => {
    const matches = materials.filter(item => {
      const supplier = extractSupplierInfo(item);
      return [name, item.name, supplier.contact, supplier.supplierSku].some(value => value.toLowerCase().includes(query));
    });
    return matches.length ? [{ name, matches }] : [];
  });
  if (documentSupplier !== null) return <SupplierDocuments supplier={documentSupplier} onClose={() => setDocumentSupplier(null)} />;
  if (comparing) return <SupplierComparison groups={directory} onClose={() => setComparing(false)} />;
  if (reorderSupplier !== null) {
    return <ReorderRequestModal supplierName={reorderSupplier} onClose={() => setReorderSupplier(null)} />;
  }
  const panel = <>
      {workspace && <><div className="flex flex-wrap items-center justify-between gap-2">
        <h2 className="text-lg font-semibold">Supplier Management</h2>
        <Button type="button" variant="outline" onClick={onClose}>Back to Inventory</Button>
      </div>
      <dl aria-label="Supplier overview" className="grid grid-cols-1 gap-2 sm:grid-cols-3">
        {[
          ['Active suppliers',directory.length],
          ['Linked materials',directory.reduce((sum,g)=>sum+g.materials.length,0)],
          ['At reorder level',directory.reduce((sum,g)=>sum+g.materials.filter(item=>isLowStockItem(item)).length,0)],
        ].map(([label, number])=><div key={label} className="rounded-lg border border-[var(--pos-border)] p-3"><dt>{label}</dt><dd className="font-semibold">{number}</dd></div>)}
      </dl>
      <div className="flex flex-wrap gap-2">
        <Button size="sm" variant="outline" onClick={onOrders}>Orders and delivery performance</Button>
        <Button size="sm" variant="outline" onClick={onImport}>Import supplier CSV</Button>
      </div></>}

      <Button size="sm" variant="outline" onClick={() => setComparing(true)}>Compare suppliers</Button>
      <Input aria-label="Search supplier directory" placeholder="Search supplier, contact, material or SKU"
        value={search} onChange={event => setSearch(event.target.value)} />
      {sections.length === 0 && <p className="py-4">{query ? 'No matching suppliers or materials.' : 'No suppliers assigned to active inventory.'}</p>}
      {sections.map(({ name, matches }) => (
        <section key={name} className="mt-4">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h3 className="font-semibold">{name}</h3>
            <Button variant="outline" size="sm" onClick={() => setDocumentSupplier(name)}
              aria-label={`Documents for ${name}`}>Documents</Button>
            <Button variant="outline" size="sm" onClick={() => setReorderSupplier(name)}
              aria-label={`Review reorder for ${name}`}>Review reorder</Button>
          </div>
          {matches.map(item => {
            const { contact, supplierSku } = extractSupplierInfo(item);
            return (
              <button key={item.id} type="button" onClick={() => onSelect(item.id)}
                className="block w-full text-left py-2 border-b border-[var(--pos-border)]">
                <span className="block">{item.name}</span>
                <span className="text-sm text-[var(--pos-text-muted)]">
                  {[contact, supplierSku && `SKU ${supplierSku}`].filter(Boolean).join(' · ')}
                </span>
              </button>
            );
          })}
        </section>
      ))}
    </>;
  return workspace ? <section aria-label="Supplier workspace" className="space-y-3">{panel}</section>
    : <Modal open onClose={onClose} title="Supplier directory" maxWidth="lg">{panel}</Modal>;
}
