import React, { useState } from 'react';
import { useApp } from '../../context/AppContext.tsx';
import { extractSupplierInfo, getAvailableStock, isLowStockItem } from '../../shared/inventoryModel.ts';
import { formatCurrency } from '../../shared/pricingEngine.ts';
import type { InventoryItem } from '../../types/inventory.ts';
import { Select } from '../ui/Primitives.tsx';
import { Modal } from '../ui/Overlays.tsx';

interface SupplierGroup { name: string; materials: InventoryItem[] }

export function SupplierComparison({ groups, onClose }: { groups: SupplierGroup[]; onClose: () => void }) {
  const { settings } = useApp();
  const [firstName, setFirstName] = useState('');
  const [secondName, setSecondName] = useState('');
  const first = groups.find(group => group.name === firstName) ?? groups[0];
  const alternatives = groups.filter(group => group !== first);
  const second = alternatives.find(group => group.name === secondName) ?? alternatives[0];
  const options = (list: SupplierGroup[]) => list.map(({name}) => ({value:name, label:name}));

  return <Modal open onClose={onClose} title="Compare suppliers" maxWidth="xl">
    {first && second ? <div className="grid gap-4 sm:grid-cols-2">
      {[first, second].map((group, index) => <section key={index} aria-label={group.name} className="min-w-0 space-y-3">
        <Select label={index === 0 ? 'First supplier' : 'Second supplier'}
          value={group.name} options={options(index === 0 ? groups : alternatives)}
          onChange={event => {
            if (index === 0) {
              if (event.target.value === second.name) setSecondName(first.name);
              setFirstName(event.target.value);
            } else setSecondName(event.target.value);
          }} />
        <p className="text-sm">Active materials: {group.materials.length} · At reorder level or below: {group.materials.filter(isLowStockItem).length}</p>
        <ul className="space-y-2">{group.materials.map(item => {
          const { leadTimeDays } = extractSupplierInfo(item);
          return <li key={item.id} className="rounded-lg border border-[var(--pos-border)] p-2 text-sm">
            <strong>{item.name}</strong>
            <div>Estimated unit cost: {formatCurrency(item.unitCost, settings.taxAndCurrency)} / {item.unit}</div>
            <div>Available: {getAvailableStock(item)} {item.unit}</div>
            <div>Supplier lead time: {leadTimeDays > 0 ? `${leadTimeDays} days` : 'Unspecified'}</div>
          </li>;
        })}</ul>
      </section>)}
    </div> : <p>Assign materials to two suppliers to compare their catalogs.</p>}
  </Modal>;
}
