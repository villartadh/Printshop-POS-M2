import { useState } from 'react';
import { Button, Input, Select } from '../../components/ui/Primitives.tsx';
import { Modal } from '../../components/ui/Overlays.tsx';
import { formatCurrency } from '../../shared/pricingEngine.ts';
import {
  calculateDynamicPrintQuote, DIMENSION_QUICK_PRESETS, PAPER_TYPE_PRESETS, PRINT_FINISHING_OPTIONS,
  type PrintFinishingOption, type PrintQuoteInput, type PrintQuoteResult,
} from '../../shared/printQuoteCalculator.ts';
import type { PrintService, ServiceConfigSelection, TaxAndCurrencyConfig } from '../../shared/types.ts';

const initial = {
  width: '8.27', height: '11.69', unit: 'in' as PrintQuoteInput['dimensionUnit'],
  paper: 'bond_80gsm', quantity: '1', finish: 'none' as PrintFinishingOption,
  design: '0', bothSides: false, rush: false,
};

export function QuickPrintEstimate({ taxCurrency, onClose, catalogServices, onReview }: {
  taxCurrency: TaxAndCurrencyConfig;
  onClose: () => void;
  catalogServices: PrintService[];
  onReview: (service: PrintService, size: Pick<ServiceConfigSelection, 'width'|'height'|'dimensionUnit'|'quantity'>) => void;
}) {
  const [draft, setDraft] = useState(initial);
  const [serviceId, setServiceId] = useState('');
  const selected = catalogServices.find(service => service.id === serviceId);
  const patch = (next: Partial<typeof initial>) => setDraft(old => ({ ...old, ...next }));
  const material = PAPER_TYPE_PRESETS.find(p => p.id === draft.paper);
  const money = (n: number) => formatCurrency(n, taxCurrency);
  let estimate: PrintQuoteResult | undefined;
  let error = '';
  try {
    estimate = calculateDynamicPrintQuote({
      width: Number(draft.width), height: Number(draft.height), quantity: Number(draft.quantity),
      dimensionUnit: draft.unit, paperTypeId: draft.paper, finishing: draft.finish,
      designFee: Number(draft.design), isRush: draft.rush, doubleSided: draft.bothSides,
    }, taxCurrency);
  } catch (e) {
    if (!(e instanceof RangeError)) throw e;
    error = e.message;
  }
  const items = estimate ? [
    ['Billed area per print', `${estimate.areaSqFt} sq ft`],
    ['Unit price before discount', money(estimate.baseUnitPrice)],
    ['Volume discount', `${estimate.bulkDiscountPercent}% (${money(estimate.volumeDiscountSavings)})`],
    ['Rush surcharge', money(estimate.rushSurcharge)],
    ['Design fee', money(estimate.designFee)],
  ] : [];

  return (
    <Modal open onClose={onClose} title="Quick print calculator" maxWidth="lg"
      footer={<>
        <Button type="button" variant="outline" onClick={() => setDraft(initial)}>Reset estimate</Button>
        <Button type="button" onClick={onClose}>Done</Button>
      </>}>
      <div className="space-y-4">
        <p className="text-sm text-[var(--pos-text-muted)]">Estimate only, before tax. Uses preset rates, not your service prices or actual stock. Estimating alone does not add an item or record a sale.</p>
        <div className="flex flex-wrap gap-2">
          {DIMENSION_QUICK_PRESETS.map(p => (
            <Button key={p.id} type="button" size="sm" variant="outline" onClick={() => patch({
              width: String(p.width), height: String(p.height), unit: p.unit,
              paper: p.recommendedPaperTypeId ?? draft.paper, bothSides: false,
            })}>{p.label}</Button>
          ))}
        </div>
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
          <Input autoFocus label="Print width" type="number" min="0" step="any" value={draft.width}
            onChange={e => patch({ width: e.target.value })} />
          <Input label="Print height" type="number" min="0" step="any" value={draft.height}
            onChange={e => patch({ height: e.target.value })} />
          <Select label="Dimension unit" value={draft.unit} options={[
            { value: 'in', label: 'Inches' }, { value: 'ft', label: 'Feet' },
            { value: 'cm', label: 'Centimeters' }, { value: 'm', label: 'Meters' },
          ]} onChange={e => patch({ unit: e.target.value as typeof draft.unit })} />
          <Select label="Print material" value={draft.paper} options={PAPER_TYPE_PRESETS.map(p => ({
            value: p.id, label: `${p.name} (${money(p.ratePerSqFt)}/sq ft)`,
          }))} onChange={e => patch({ paper: e.target.value, bothSides: false })} />
          <Input label="Print quantity" type="number" min="1" step="1" value={draft.quantity}
            onChange={e => patch({ quantity: e.target.value })} />
          <Select label="Finishing" value={draft.finish} options={PRINT_FINISHING_OPTIONS.map(f => ({
            value: f.id, label: `${f.label} (${money(f.ratePerSqFt)}/sq ft)`,
          }))} onChange={e => patch({ finish: e.target.value as PrintFinishingOption })} />
          <Input label="Design fee" type="number" min="0" step="0.01" value={draft.design}
            onChange={e => patch({ design: e.target.value })} />
          <label className="flex items-center gap-2 text-sm"><input type="checkbox" checked={draft.bothSides}
            disabled={!material?.supportsDoubleSided} onChange={e => patch({ bothSides: e.target.checked })} /> Double-sided</label>
          <label className="flex items-center gap-2 text-sm"><input type="checkbox" checked={draft.rush}
            onChange={e => patch({ rush: e.target.checked })} /> Rush (+25%)</label>
        </div>
        {error && <p role="alert" className="text-sm text-red-600">{error}</p>}
        {catalogServices.length > 0 && <section aria-label="Review a catalog service" className="space-y-2 rounded-lg border border-[var(--pos-border)] p-3">
          <Select label="Match to a catalog service" value={serviceId}
            options={[{value:'',label:'Choose a service'},...catalogServices.map(s=>({value:s.id,label:`${s.name} (${s.sku})`}))]}
            onChange={e=>setServiceId(e.target.value)} />
          <p className="text-sm">Only size and quantity carry over. Choose the real material, options and any fees in the service review.</p>
          <Button type="button" disabled={!estimate || !selected} onClick={() => {
            if (!estimate || !selected) return;
            onReview(selected,{width:Number(draft.width),height:Number(draft.height),dimensionUnit:draft.unit,quantity:Number(draft.quantity)});
          }}>Review catalog pricing</Button>
        </section>}
        {estimate && <section aria-label="Print estimate breakdown" className="rounded-lg border border-[var(--pos-border)] p-3 space-y-2">
          <dl className="grid grid-cols-[1fr_auto] gap-2 text-sm">
            {items.map(([label, value]) => <div key={label} className="contents"><dt>{label}</dt><dd>{value}</dd></div>)}
            <dt className="font-semibold">Estimated total</dt>
            <dd className="font-semibold" data-testid="quick-print-total">{money(estimate.finalTotal)}</dd>
          </dl>
          <p className="select-text text-xs text-[var(--pos-text-muted)]">{estimate.summaryLabel} · Estimated total {money(estimate.finalTotal)}</p>
        </section>}
      </div>
    </Modal>
  );
}
