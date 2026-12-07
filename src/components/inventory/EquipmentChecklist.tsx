import { useEffect, useState, type FormEvent } from 'react';
import { apiRequest } from '../../services/apiClient.ts';
import {
  CHECKLIST_LIMIT, CHECKLIST_NAME_LIMIT, EQUIPMENT_CHECKLIST_URL,
  type ChecklistEntry, type EquipmentChecklist as Checklist,
} from '../../shared/equipmentChecklist.ts';
import { Modal } from '../ui/Overlays.tsx';
import { Button, Input, Select } from '../ui/Primitives.tsx';

const blank: Omit<ChecklistEntry, 'id'> = { name: '', kind: 'equipment', ready: false };

export function EquipmentChecklist({ onClose }: { onClose: () => void }) {
  const [data, setData] = useState<Checklist>();
  const [draft, setDraft] = useState<Omit<ChecklistEntry, 'id'> & { id?: string }>(blank);
  const [removeId, setRemoveId] = useState<string>();
  const [pending, setPending] = useState(false);
  const [reload, setReload] = useState(0);
  const [error, setError] = useState('');
  const [needsReload, setNeedsReload] = useState(false);
  useEffect(() => {
    const controller = new AbortController();
    apiRequest<Checklist>(EQUIPMENT_CHECKLIST_URL, { signal: controller.signal })
      .then(result => { if (!controller.signal.aborted) setData(result); })
      .catch((err: Error) => { if (!controller.signal.aborted) setError(err.message); });
    return () => controller.abort();
  }, [reload]);

  async function mutate(payload: object) {
    if (!data || pending || needsReload) return;
    setPending(true);
    setError('');
    try {
      setData(await apiRequest<Checklist>(EQUIPMENT_CHECKLIST_URL, {
        method: 'PUT', body: JSON.stringify({ ...payload, revision: data.revision }),
      }));
      setDraft(blank);
      setRemoveId(undefined);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Could not save the checklist.');
      setNeedsReload(true);
    } finally {
      setPending(false);
    }
  }

  function submit(event: FormEvent) {
    event.preventDefault();
    if (draft.name.trim()) void mutate({ ...draft, action: 'save' });
  }

  return <Modal open onClose={() => { if (!pending) onClose(); }} title="Equipment and supplies checklist" maxWidth="lg">
    <div className="space-y-4">
      <p className="text-sm text-[var(--pos-text-muted)]">Track what is ready for shop use. This list does not change inventory stock or expenses.</p>
      {error && <div role="alert" className="text-sm text-[var(--pos-error)]">{error}</div>}
      {(needsReload || (!data && error)) && <Button type="button" variant="outline" onClick={() => {
        setData(undefined); setError(''); setNeedsReload(false); setRemoveId(undefined); setDraft(blank);
        setReload(value => value + 1);
      }}>Reload checklist</Button>}
      {!data && !error && <p role="status">Loading checklist…</p>}
      {data && <>
        <p className="text-sm font-medium">{data.entries.filter(item => item.ready).length} of {data.entries.length} ready</p>
        {data.entries.length === 0 && <p className="text-sm">No checklist items yet.</p>}
        <ul className="space-y-2">
          {data.entries.map(item => <li key={item.id} className="flex flex-wrap items-center justify-between gap-2 rounded border border-[var(--pos-border)] p-2">
            <label className="flex items-center gap-2 text-sm break-all">
              <input type="checkbox" checked={item.ready} disabled={pending || needsReload || Boolean(draft.id) || Boolean(removeId)}
                onChange={event => void mutate({ ...item, ready: event.currentTarget.checked, action: 'save' })} />
              {item.name}
              <span className="text-[var(--pos-text-muted)]">({item.kind === 'equipment' ? 'Equipment' : 'Supply'})</span>
            </label>
            {removeId === item.id ? <div className="flex gap-2">
              <Button type="button" size="sm" disabled={pending || needsReload} onClick={() => void mutate({ id: item.id, action: 'remove' })}>Confirm removal</Button>
              <Button type="button" size="sm" variant="outline" disabled={pending} onClick={() => setRemoveId(undefined)}>Keep item</Button>
            </div> : <div className="flex gap-2">
              <Button type="button" size="sm" variant="outline" aria-label={`Edit ${item.name}`} disabled={pending || needsReload || Boolean(removeId)} onClick={() => setDraft(item)}>Edit</Button>
              <Button type="button" size="sm" variant="outline" aria-label={`Remove ${item.name}`} disabled={pending || needsReload || Boolean(draft.id) || Boolean(removeId)} onClick={() => setRemoveId(item.id)}>Remove</Button>
            </div>}
          </li>)}
        </ul>
        <form className="flex flex-wrap items-end gap-2" onSubmit={submit}>
          <Input label="Item name" value={draft.name} maxLength={CHECKLIST_NAME_LIMIT} required disabled={pending || Boolean(removeId)}
            onChange={event => setDraft({ ...draft, name: event.currentTarget.value })} />
          <Select label="Item type" value={draft.kind} disabled={pending || Boolean(removeId)}
            options={[{ value: 'equipment', label: 'Equipment' }, { value: 'supply', label: 'Supply' }]}
            onChange={event => setDraft({ ...draft, kind: event.currentTarget.value === 'supply' ? 'supply' : 'equipment' })} />
          <Button type="submit" disabled={!draft.name.trim() || pending || needsReload || Boolean(removeId) ||
            (!draft.id && data.entries.length >= CHECKLIST_LIMIT)}>{draft.id ? 'Save item' : 'Add checklist item'}</Button>
          {draft.id && <Button type="button" variant="outline" disabled={pending} onClick={() => setDraft(blank)}>Cancel edit</Button>}
        </form>
        {data.entries.length >= CHECKLIST_LIMIT && <p className="text-sm">The checklist is full (100 items).</p>}
      </>}
    </div>
  </Modal>;
}
