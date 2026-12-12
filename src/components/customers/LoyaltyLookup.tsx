import {ScanQrImage} from '../ui/ScanQrImage.tsx';
import React, { useState } from 'react';
import { customerIdFromLoyaltyCard } from '../../shared/loyaltyCard.ts';
import type { Customer } from '../../shared/types.ts';
import { Modal } from '../ui/Overlays.tsx';
import { Button, Input } from '../ui/Primitives.tsx';

export function LoyaltyLookup({ customers, onClose, onSelect }: {
  customers: Customer[];
  onClose: () => void;
  onSelect: (id: string) => void;
}) {
  const [code, setCode] = useState('');
  const [attempted, setAttempted] = useState(false);
  const id = attempted ? customerIdFromLoyaltyCard(code) : null;
  const matching = id ? customers.filter(row => row.id === id) : [];
  const customer = matching.length === 1 ? matching[0] : null;

  return <Modal open onClose={onClose} title="Look up loyalty card" maxWidth="sm">
    <form className="space-y-3" onSubmit={event => {
      event.preventDefault();
      setAttempted(true);
    }}>
      <p className="text-sm">Scan with a keyboard-style QR scanner or paste the card code, then review the customer.</p>
      <Input label="Loyalty card code" autoFocus value={code} maxLength={140} onChange={event => {
        setCode(event.target.value);
        setAttempted(false);
      }} />
      <Button type="submit" size="sm" disabled={!code.trim()}>Find customer</Button>
      <ScanQrImage onCode={value=>{setCode(value); setAttempted(false);}} />
      {attempted && !customer && <p role="alert">No matching loyalty card in this customer list.</p>}
      {customer && <div className="space-y-2">
        <p role="status">Matched customer: <strong>{customer.name}</strong></p>
        <Button type="button" size="sm" onClick={() => onSelect(customer.id)}>Use this customer</Button>
      </div>}
    </form>
  </Modal>;
}
