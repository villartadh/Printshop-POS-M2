import { useState } from 'react';
import { apiRequest } from '../../services/apiClient.ts';
import { SUPPLIER_CSV_MAX_BYTES, SUPPLIER_CSV_TEMPLATE, SUPPLIER_CSV_URL, type SupplierCsvPreview } from '../../shared/supplierCsvImport.ts';
import { Modal } from '../ui/Overlays.tsx';
import { Button } from '../ui/Primitives.tsx';

type Props = { onClose: () => void; onApplied: (count: number) => void };

export function SupplierCsvImport({ onClose, onApplied }: Props) {
  const [csv, setCsv] = useState('');
  const [preview, setPreview] = useState<SupplierCsvPreview>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  async function review() {
    setBusy(true);
    setError('');
    setPreview(undefined);
    try {
      setPreview(await apiRequest<SupplierCsvPreview>(SUPPLIER_CSV_URL, {
        method: 'POST', body: JSON.stringify({ action: 'preview', csv }),
      }));
    } catch (err) { setError((err as Error).message); }
    finally { setBusy(false); }
  }
  async function apply() {
    if (!preview?.changes.length) return;
    setBusy(true);
    setError('');
    try {
      const result = await apiRequest<{ updated: number }>(SUPPLIER_CSV_URL, {
        method: 'POST', body: JSON.stringify({ action: 'apply', csv, revision: preview.revision }),
      });
      onApplied(result.updated);
    } catch (err) {
      setError((err as Error).message);
      setPreview(undefined);
    } finally { setBusy(false); }
  }
  return <Modal open onClose={() => { if (!busy) onClose(); }} title="Import supplier CSV" maxWidth="xl">
    <div className="space-y-3">
      <p className="text-sm">Review supplier details before updating existing inventory SKUs. Blank optional fields keep their current values. Stock quantities and costs are not changed.</p>
      <a className="underline text-sm" href={`data:text/csv;charset=utf-8,${encodeURIComponent(SUPPLIER_CSV_TEMPLATE)}`} download="supplier-import-template.csv">Download CSV template</a>
      <label className="block text-sm">Supplier CSV file
        <input className="ml-2" type="file" accept=".csv,text/csv" disabled={busy} onChange={async event => {
          const file = event.currentTarget.files?.[0];
          setCsv(''); setPreview(undefined); setError('');
          if (!file) return;
          if (file.size > SUPPLIER_CSV_MAX_BYTES) { setError('Supplier CSV must be 64 KB or smaller.'); return; }
          setBusy(true);
          try { setCsv(await file.text()); }
          catch { setError('Could not read this CSV file.'); }
          finally { setBusy(false); }
        }} />
      </label>
      {error && <p role="alert" className="text-sm text-[var(--pos-error)]">{error}</p>}
      <Button disabled={!csv || busy} onClick={() => void review()}>Review supplier changes</Button>
      {preview && <p role="status" className="text-sm">{preview.changes.length ? `${preview.changes.length} inventory item(s) will change.` : 'No supplier details need updating.'}</p>}
      {Boolean(preview?.changes.length) && <>
        <div className="overflow-auto">
          <table className="w-full text-left text-sm">
            <thead><tr><th scope="col">Material</th><th scope="col">Field</th><th scope="col">Current</th><th scope="col">Proposed</th></tr></thead>
            <tbody>{preview?.changes.flatMap(row => ([
              ['supplier', 'Supplier'], ['supplierContact', 'Contact'], ['supplierSku', 'Supplier SKU'], ['leadTimeDays', 'Lead time (days)'],
            ] as const).filter(([key]) => row.before[key] !== row.after[key]).map(([key, label]) =>
              <tr key={`${row.id}-${key}`}><th scope="row" className="pr-2">{row.material} ({row.sku})</th>
                <td className="pr-2">{label}</td><td className="pr-2 break-all">{row.before[key] === '' ? 'Not set' : row.before[key]}</td>
                <td className="break-all">{row.after[key]}</td></tr>))}
            </tbody>
          </table>
        </div>
        <Button disabled={busy} onClick={() => void apply()}>Apply reviewed supplier changes</Button>
      </>}
    </div>
  </Modal>;
}
