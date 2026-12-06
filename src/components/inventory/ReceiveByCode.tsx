import React, { useState } from 'react';
import type { InventoryItem } from '../../types/inventory.ts';
import { Modal } from '../ui/Overlays.tsx';
import { Button, Input } from '../ui/Primitives.tsx';

export function ReceiveByCode({items, onSelect, onClose}: {
  items: InventoryItem[];
  onSelect: (item: InventoryItem) => void;
  onClose: () => void;
}) {
  const [code, setCode] = useState('');
  const [error, setError] = useState('');

  function findMaterial(event: React.FormEvent) {
    event.preventDefault();
    const value = code.trim();
    if (!value) return;
    const sku = value.toLowerCase();
    const matches = items.filter(item => !item.archivedAt &&
      (item.barcode === value || item.sku.toLowerCase() === sku));
    if (matches.length === 1) onSelect(matches[0]);
    else setError(matches.length ? 'Multiple materials match. Check the code or select the material from Inventory.' : 'No active material matches this code.');
  }

  return <Modal open title="Receive by barcode or SKU" onClose={onClose} maxWidth="sm">
    <form className="space-y-3" onSubmit={findMaterial}>
      <Input label="Scan barcode or enter SKU" autoFocus autoComplete="off" value={code}
        onChange={event => { setCode(event.target.value); setError(''); }} />
      {error && <p role="alert">{error}</p>}
      <Button type="submit" disabled={!code.trim()}>Review delivery</Button>
    </form>
  </Modal>;
}
