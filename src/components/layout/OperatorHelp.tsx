import { useState } from 'react';
import { Modal } from '../ui/Overlays.tsx';
import { Input } from '../ui/Primitives.tsx';
import type { ModuleId } from '../../shared/types.ts';
import { MODULE_META } from './navigationMeta.ts';

const guides: Record<ModuleId, string> = {
  pos: 'Open your shift, choose a service, review the cart and record the confirmed payment. F4 searches services; F9 holds an order; F10 recalls it. If a record is pending, check Offline recovery before collecting again.',
  jobs: 'Use job status to organize production. Check the item, due date, customer and balance before releasing the job.',
  services: 'Use a service template for a starting configuration. Review your own prices, category, paper rates and inventory bindings before saving.',
  inventory: 'Review stock movements and available quantities before receiving or adjusting stock. Managers can open Supplier Management to view linked materials and compare suppliers.',
  customers: 'Select an existing customer by name. For credit sales and collections, confirm the customer and review the outstanding balance.',
  shifts: 'Open a shift before accepting sales. At close, reconcile counted cash with recorded cash before confirming.',
  dashboard: 'Use the dashboard to review shop activity. For reporting periods and totals open Finance.',
  finance: 'Select the reporting period and distinguish billed sales, collections, balances and expenses. Check receipt history for reversals.',
  devices: 'Check the selected printer and use a sample document. A print preview does not prove the paper copy printed.',
  settings: 'Review branding, currencies and receipt settings. Use verified backups and keep preview data separate from your real shop database.',
};

export function OperatorHelp({module, onClose}: {module: ModuleId; onClose: () => void}) {
  const [query, setQuery] = useState('');
  const term = query.trim().toLowerCase();
  const matches = term ? (Object.keys(guides) as ModuleId[]).filter(key =>
    (MODULE_META[key].label + ' ' + guides[key]).toLowerCase().includes(term)) : [module];
  return <Modal open title="Operator Help" onClose={onClose} maxWidth="md">
    <div className="space-y-3">
      <Input autoFocus label="Search operator help" value={query} onChange={e => setQuery(e.target.value)} />
      {!matches.length && <p role="status">No matching guide. Try service, printer, or shift.</p>}
      {matches.map(key => <section key={key} className="rounded-lg border border-[var(--pos-border)] p-3">
        <h3 className="font-semibold">{MODULE_META[key].label}</h3>
        <p className="mt-1 text-sm">{guides[key]}</p>
      </section>)}
    </div>
  </Modal>;
}
