import React, { useMemo, useRef, useState } from 'react';
import { Archive, Copy, Edit3, Plus, Star, Trash2 } from 'lucide-react';
import { useApp } from '../../context/AppContext.tsx';
import { formatCurrency } from '../../shared/pricingEngine.ts';
import { documentRows, hasDocumentPricing, isPaperMaterial, makeDocumentGroups, PAPER_SIZES, PRINT_MODES,
  type DocumentRow, type PaperSize, type PrintMode } from '../../shared/documentPrinting.ts';
import { SERVICE_BLUEPRINTS, type ServiceBlueprint } from '../../shared/originalServiceBlueprints.ts';
import type { PricingMethod, PrintService, ServiceAttributeGroup, TaxAndCurrencyConfig } from '../../shared/types.ts';
import { Button, Card, Input, Select, StatusIndicator } from '../../components/ui/Primitives.tsx';
import { DataTable } from '../../components/ui/DataTable.tsx';
import { Modal } from '../../components/ui/Overlays.tsx';
import { AVAILABLE_SERVICE_ICONS, ServiceIcon } from '../../components/ui/ServiceIcon.tsx';

type PaperDraft = {material: string; bw: string; color: string};
type PaperDrafts = Partial<Record<PaperSize, PaperDraft>>;
const blankPaper = {material:'', bw:'', color:''};
type ConsumableRow = { key: number; inventoryItemId: string; quantity: string };

type GroupKey = ServiceAttributeGroup['key'];
type OptionDraft = {id:string; label:string; price:string; multiplier?:number};
type GroupDraft = {key:GroupKey; label:string; options:OptionDraft[]; defaultOptionId:string};
const OPTION_GROUPS: ReadonlyArray<{value:GroupKey;label:string}> = [
  {value:'finishing',label:'Finishing'}, {value:'materialType',label:'Material'},
  {value:'paperType',label:'Paper type'}, {value:'paperThickness',label:'Paper thickness'},
  {value:'paperSize',label:'Paper size'}, {value:'colorMode',label:'Print color'},
  {value:'sides',label:'Print sides'}, {value:'printPlacement',label:'Print coverage'}, {value:'laminate',label:'Protective laminate'},
];

const SERVICE_STARTERS: ReadonlyArray<{
  label: string;
  method: PricingMethod;
  unit: string;
  pages?: boolean;
  dimensions?: boolean;
  production?: boolean;
}> = [
  { label:'Document printing', method:'per_page', unit:'page', pages:true },
  { label:'Large-format signage', method:'per_sqft', unit:'sq ft', dimensions:true, production:true },
  { label:'Photo and ID package', method:'per_set', unit:'set' },
  { label:'Finishing and binding', method:'per_piece', unit:'pc' },
];

const PRICING_METHODS: Array<{ value: PricingMethod; label: string }> = [
  { value: 'per_page', label: 'Per Page' },
  { value: 'per_sheet', label: 'Per Sheet' },
  { value: 'per_copy', label: 'Per Copy' },
  { value: 'per_piece', label: 'Per Piece' },
  { value: 'per_set', label: 'Per Set' },
  { value: 'per_sqft', label: 'Per Square Foot' },
  { value: 'per_linear_ft', label: 'Per Linear Foot' },
  { value: 'per_meter', label: 'Per Meter' },
  { value: 'per_hour', label: 'Per Hour' },
  { value: 'fixed', label: 'Fixed Service Price' },
  { value: 'tiered_bulk', label: 'Bulk Tiered Pricing' },
  { value: 'formula', label: 'Formula-Based Pricing' },
];

function RateMargin({rate, cost, currency}: {rate:string|number; cost:string|number; currency:TaxAndCurrencyConfig}) {
  if (rate === '' || cost === '') return null;
  const price = Number(rate), estimate = Number(cost);
  if (!Number.isFinite(price) || !Number.isFinite(estimate) || price < 0 || estimate < 0) return null;
  const profit = price - estimate;
  const margin = price > 0 ? (100 * profit / price).toFixed(1) + '%' : '—';
  return <div className="text-xs font-normal text-[var(--pos-text-muted)]">
    Estimated profit per unit {formatCurrency(profit, currency)} · Margin {margin}
  </div>;
}

export const ServicesModule: React.FC = () => {
  const {
    settings,
    categories,
    services,
    inventory,
    createCategory,
    deleteCategory,
    saveService,
    deleteService,
    session,
  } = useApp();

  const taxCurr = settings.taxAndCurrency;
  const canEdit = session?.user.role === 'admin' || session?.user.role === 'manager';

  const [tab, setTab] = useState<'services' | 'categories'>('services');
  const [search, setSearch] = useState('');
  const [showArchived, setShowArchived] = useState(false);
  const [editorOpen, setEditorOpen] = useState(false);
  const [newCategoryName, setNewCategoryName] = useState('');
  const [firstCategoryName, setFirstCategoryName] = useState('');
  const [editorError, setEditorError] = useState('');
  const [editorAction, setEditorAction] = useState<'category' | 'save' | null>(null);
  const actionLock = useRef(false);

  // Service Form State
  const [copySource, setCopySource] = useState<PrintService>();
  const [editingId, setEditingId] = useState<string | undefined>(undefined);
  const [name, setName] = useState('');
  const [sku, setSku] = useState('');
  const [categoryId, setCategoryId] = useState(categories[0]?.id || '');
  const [description, setDescription] = useState('');
  const [iconName, setIconName] = useState('Printer');
  const [pricingMethod, setPricingMethod] = useState<PricingMethod>('per_page');
  const [basePrice, setBasePrice] = useState('5');
  const [unitLabel, setUnitLabel] = useState('page');
  const [costEstimate, setCostEstimate] = useState('1');
  const [formulaExpression, setFormulaExpression] = useState('');
  const [requiresConfiguration, setRequiresConfiguration] = useState(true);
  const [requiresProductionJob, setRequiresProductionJob] = useState(false);
  const [allowCustomDimensions, setAllowCustomDimensions] = useState(false);
  const [allowPagesAndCopies, setAllowPagesAndCopies] = useState(true);
  const [allowRushFee, setAllowRushFee] = useState(true);
  const [rushFeePercent, setRushFeePercent] = useState('25');
  const [isFavorite, setIsFavorite] = useState(false);
  const [consumables, setConsumables] = useState<ConsumableRow[]>([]);
  const [tiers, setTiers] = useState<Array<{key:number; minQty:string; unitPrice:string}>>([]);
  const nextTierKey = useRef(0);
  const [optionGroups,setOptionGroups] = useState<GroupDraft[]>([]);
  const [documentRates, setDocumentRates] = useState(false);
  const [paperDrafts, setPaperDrafts] = useState<PaperDrafts>({});
  const nextConsumableKey = useRef(0);
  const activeMaterials = inventory.filter((item) => !item.archivedAt);
  const paperOptions = (size: PaperSize) => activeMaterials.filter(item => isPaperMaterial(item,size));
  const paperDraft = (size: PaperSize) => {
    const choices = paperOptions(size);
    return paperDrafts[size] ?? {...blankPaper, material: choices.length === 1 ? choices[0].id : ''};
  };
  const updatePaper = (size: PaperSize, fields: Partial<PaperDraft>) => {
    const next = {...paperDraft(size), ...fields};
    setPaperDrafts(old => ({...old, [size]:next}));
    setEditorError('');
  };
  const updateConsumable = (key: number, change: Partial<Omit<ConsumableRow, 'key'>>) => {
    setConsumables((rows) => rows.map((row) => row.key === key ? { ...row, ...change } : row));
    setEditorError('');
  };

  const categoryAvailable = categories.some((category) => category.id === categoryId);
  const resetEditorFeedback = () => {
    setFirstCategoryName('');
    setEditorError('');
  };
  const closeEditor = () => {
    if (!actionLock.current) setEditorOpen(false);
  };

  const openNewEditor = () => {
    resetEditorFeedback();
    setTiers([]);
    setCopySource(undefined);
    setEditingId(undefined);
    setName('');
    setSku(`SRV-${Date.now().toString().slice(-4)}`);
    setCategoryId(categories[0]?.id || '');
    setDescription('');
    setIconName('Printer');
    setPricingMethod('per_page');
    setBasePrice('5');
    setUnitLabel('page');
    setCostEstimate('1');
    setFormulaExpression('');
    setRequiresConfiguration(true);
    setRequiresProductionJob(false);
    setAllowCustomDimensions(false);
    setAllowPagesAndCopies(true);
    setAllowRushFee(true);
    setRushFeePercent('25');
    setIsFavorite(false);
    setConsumables([]);
    setDocumentRates(false);
    setOptionGroups([]);
    setPaperDrafts({});
    setEditorOpen(true);
  };

  const applyServiceStarter = (starter: (typeof SERVICE_STARTERS)[number]) => {
    if (editingId || copySource || documentRates || actionLock.current) return;
    // Starter settings never supply a selling price, cost, SKU, or inventory binding.
    setName(current => !current.trim() || SERVICE_STARTERS.some(s=>s.label===current) ? starter.label : current);
    setPricingMethod(starter.method);
    setUnitLabel(starter.unit);
    setBasePrice('');
    setCostEstimate('');
    setRequiresConfiguration(Boolean(starter.pages || starter.dimensions));
    setRequiresProductionJob(Boolean(starter.production));
    setAllowCustomDimensions(Boolean(starter.dimensions));
    setAllowPagesAndCopies(Boolean(starter.pages));
    setAllowRushFee(false);
    setRushFeePercent('0');
    setFormulaExpression('');
    setEditorError('');
  };

  const applyOriginalTemplate = (template: ServiceBlueprint) => {
    if (editingId || copySource || documentRates || actionLock.current) return;
    setName(current => !current.trim() || SERVICE_BLUEPRINTS.some(t => t.name === current) || SERVICE_STARTERS.some(t => t.label === current) ? template.name : current);
    setPricingMethod(template.pricingMethod);
    setUnitLabel(template.unitLabel);
    setDescription(template.tagline);
    setIconName(template.iconName);
    setBasePrice('');
    setCostEstimate('');
    setRequiresConfiguration(template.requiresConfiguration);
    setRequiresProductionJob(template.requiresProductionJob);
    setAllowCustomDimensions(template.allowCustomDimensions);
    setAllowPagesAndCopies(template.allowPagesAndCopies);
    setAllowRushFee(false);
    setRushFeePercent('0');
    setFormulaExpression(template.formulaExpression ?? '');
    setOptionGroups(template.attributeGroups.map(g => ({
      key:g.key, label:g.label, defaultOptionId:g.defaultOptionId,
      options:g.options.map(o=>({id:o.id,label:o.label,price:'0'})),
    })));
    setTiers([]);
    setEditorError('');
  };

  const openEditEditor = (s: PrintService, copy = false) => {
    resetEditorFeedback();
    setTiers((s.bulkTiers ?? []).map(tier=>({key:nextTierKey.current++, minQty:String(tier.minQty), unitPrice:String(tier.unitPrice)})));
    setCopySource(copy ? s : undefined);
    setEditingId(copy ? undefined : s.id);
    setName(copy ? s.name + ' (copy)' : s.name);
    setSku(copy ? '' : s.sku);
    setCategoryId(s.categoryId);
    setDescription(s.description);
    setIconName(s.iconName);
    setPricingMethod(s.pricingMethod);
    setBasePrice(String(s.basePrice));
    setUnitLabel(s.unitLabel);
    setCostEstimate(String(s.costEstimate));
    setFormulaExpression(s.formulaExpression || '');
    setRequiresConfiguration(s.requiresConfiguration);
    setRequiresProductionJob(s.requiresProductionJob);
    setAllowCustomDimensions(s.allowCustomDimensions);
    setAllowPagesAndCopies(s.allowPagesAndCopies);
    setAllowRushFee(s.allowRushFee);
    setRushFeePercent(String(s.rushFeePercent));
    setIsFavorite(!copy && s.isFavorite);
    const pricedDocument=hasDocumentPricing(s);
    setDocumentRates(pricedDocument);
    setOptionGroups(pricedDocument ? [] : s.attributeGroups.map(g=>({
      key:g.key,label:g.label,defaultOptionId:g.defaultOptionId,
      options:g.options.map(o=>({id:o.id,label:o.label,price:String(o.priceDelta),multiplier:o.priceMultiplier})),
    })));
    setPaperDrafts(Object.fromEntries(documentRows(s).map(r=>[r.size,{
      material:r.inventoryItemId, bw:String(r.rates.bw ?? ''), color:String(r.rates.color ?? ''),
    }])));
    setConsumables(s.consumables.map((binding) => ({
      key: nextConsumableKey.current++,
      inventoryItemId: binding.inventoryItemId,
      quantity: String(binding.quantityPerUnit),
    })));
    setEditorOpen(true);
  };

  const addFirstCategory = async () => {
    if (!canEdit || actionLock.current || !firstCategoryName.trim()) return;
    actionLock.current = true;
    setEditorAction('category');
    setEditorError('');
    try {
      const category = await createCategory(firstCategoryName.trim());
      setCategoryId(category.id);
      setFirstCategoryName('');
    } catch {
      setEditorError('Category could not be created. Check the name or try again.');
    } finally {
      actionLock.current = false;
      setEditorAction(null);
    }
  };

  const handleSaveService = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canEdit || actionLock.current) return;
    if (!categoryAvailable) {
      setEditorError('Choose a service category before saving.');
      return;
    }
    const bulkTiers = documentRates ? [] : tiers.map(row=>({minQty:Number(row.minQty),unitPrice:Number(row.unitPrice)}));
    if (!documentRates && (tiers.some(row=>!row.minQty.trim() || !row.unitPrice.trim()) ||
        bulkTiers.some(tier=>!Number.isFinite(tier.minQty) || tier.minQty<=0 || !Number.isFinite(tier.unitPrice) || tier.unitPrice<0) ||
        new Set(bulkTiers.map(tier=>tier.minQty)).size !== bulkTiers.length)) {
      setEditorError('Each bulk tier needs a distinct positive minimum quantity and a nonnegative unit price.');
      return;
    }
    const attributeGroups: ServiceAttributeGroup[] = [];
    if (!documentRates) for (const group of optionGroups) {
      const labels=group.options.map(o=>o.label.trim().toLowerCase());
      if (!group.label.trim() || !group.options.length || labels.some(l=>!l) || new Set(labels).size!==labels.length ||
          !group.options.some(o=>o.id===group.defaultOptionId) || group.options.some(o=>
            !/^-?\d+(?:\.\d{1,2})?$/.test(o.price.trim()) || Math.abs(Number(o.price))>1e6)) {
        setEditorError('Each option group needs a label, distinct options, a default, and valid price adjustments.');
        return;
      }
      attributeGroups.push({key:group.key,label:group.label.trim(),defaultOptionId:group.defaultOptionId,
        options:group.options.map(o=>({id:o.id,label:o.label.trim(),priceDelta:Number(o.price),priceMultiplier:o.multiplier}))});
    }
    const bindings: PrintService['consumables'] = [];
    const seenMaterials = new Set<string>();
    for (const [index, row] of consumables.entries()) {
      if (!activeMaterials.some((item) => item.id === row.inventoryItemId)) {
        setEditorError(`Choose an active inventory material for consumable ${index + 1}, or remove that row.`);
        return;
      }
      if (seenMaterials.has(row.inventoryItemId)) {
        setEditorError('Each inventory material can only be linked once. Combine its quantities in one row.');
        return;
      }
      const quantityPerUnit = Number(row.quantity);
      if (!/^\d+(?:\.\d{1,2})?$/.test(row.quantity) || !Number.isFinite(quantityPerUnit) || quantityPerUnit < 0.01) {
        setEditorError(`Enter a positive quantity with up to two decimal places for consumable ${index + 1}.`);
        return;
      }
      seenMaterials.add(row.inventoryItemId);
      bindings.push({ inventoryItemId: row.inventoryItemId, quantityPerUnit });
    }
    if (copySource && (!sku.trim() || services.some(service => service.sku.trim().toLowerCase() === sku.trim().toLowerCase()))) {
      setEditorError('Choose a different SKU for the new service.');
      return;
    }
    const existing = copySource ?? services.find((s) => s.id === editingId);
    if (!documentRates && existing && hasDocumentPricing(existing) && !(Number(basePrice) > 0)) {
      setEditorError('Set a new base price before removing the document price grid.');
      return;
    }
    const printRows: DocumentRow[] = [];
    if (documentRates) {
      for (const size of PAPER_SIZES) {
        const row = paperDraft(size);
        const rates: DocumentRow['rates'] = {};
        for (const {id,label} of PRINT_MODES) {
          const raw = row[id];
          if (!raw) continue;
          if (!/^\d+(?:\.\d{1,2})?$/.test(raw) || Number(raw) < 0.01 || Number(raw) > 1e6) {
            setEditorError(`Enter a positive ${size} ${label} price with up to two decimal places.`);
            return;
          }
          rates[id as PrintMode] = Number(raw);
        }
        if (!Object.keys(rates).length) continue;
        if (!paperOptions(size).some(item => item.id === row.material)) {
          setEditorError(`Choose active ${size} bond paper stocked in sheets.`);
          return;
        }
        if (seenMaterials.has(row.material)) {
          setEditorError(`Remove ${size} paper from extra consumables to avoid deducting it twice.`);
          return;
        }
        printRows.push({size, inventoryItemId:row.material, rates});
      }
      if (!printRows.length) {
        setEditorError('Set at least one price for an available paper size.');
        return;
      }
    }
    actionLock.current = true;
    setEditorAction('save');
    setEditorError('');
    try {
      await saveService({
        id: editingId,
        copySourceId: copySource?.id,
        name,
        sku: copySource ? sku.trim() : sku,
        categoryId,
        description,
        iconName,
        pricingMethod: documentRates ? 'per_page' : pricingMethod,
        basePrice: documentRates ? 0 : Number(basePrice) || 0,
        unitLabel: documentRates ? 'page' : unitLabel,
        costEstimate: Number(costEstimate) || 0,
        formulaExpression,
        requiresConfiguration: documentRates || requiresConfiguration || attributeGroups.length>0,
        requiresProductionJob,
        allowCustomDimensions: !documentRates && allowCustomDimensions,
        allowPagesAndCopies: documentRates || allowPagesAndCopies,
        allowRushFee,
        rushFeePercent: rushFeePercent.trim() ? Number(rushFeePercent) : 25,
        defaultDesignFee: existing?.defaultDesignFee || 0,
        bulkTiers,
        attributeGroups: documentRates ? makeDocumentGroups(printRows) : attributeGroups,
        consumables: bindings,
        isFavorite,
        isArchived: !copySource && (existing?.isArchived || false),
      });
      setEditorOpen(false);
    } catch (error) {
      const detail = error instanceof Error && error.message.length <= 200 && !/[<>]/.test(error.message)
        ? error.message : 'Please check the connection and try again.';
      setEditorError('Service could not be saved. ' + detail);
    } finally {
      actionLock.current = false;
      setEditorAction(null);
    }
  };

  const filtered = useMemo(() => {
    const q = search.trim().toLowerCase();
    return services
      .filter((s) => (showArchived ? true : !s.isArchived))
      .filter(
        (s) =>
          !q ||
          s.name.toLowerCase().includes(q) ||
          s.sku.toLowerCase().includes(q) ||
          s.description.toLowerCase().includes(q),
      );
  }, [services, showArchived, search]);

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-xl font-bold text-[var(--pos-text)]">Printing Services & Pricing</h1>
          <p className="text-xs text-[var(--pos-text-muted)]">
            Configure service pricing rules, bulk tiers, formulas, and material consumption
          </p>
        </div>

        <div className="flex items-center gap-2">
          <div className="flex items-center gap-1 p-1 bg-slate-100 dark:bg-slate-800 rounded-lg">
            <button
              type="button"
              onClick={() => setTab('services')}
              className={`px-3 py-1 text-xs font-medium rounded-md cursor-pointer ${
                tab === 'services'
                  ? 'bg-[var(--pos-surface)] text-[var(--pos-text)] shadow-xs'
                  : 'text-[var(--pos-text-muted)]'
              }`}
            >
              Services ({services.length})
            </button>
            <button
              type="button"
              onClick={() => setTab('categories')}
              className={`px-3 py-1 text-xs font-medium rounded-md cursor-pointer ${
                tab === 'categories'
                  ? 'bg-[var(--pos-surface)] text-[var(--pos-text)] shadow-xs'
                  : 'text-[var(--pos-text-muted)]'
              }`}
            >
              Categories ({categories.length})
            </button>
          </div>
          {canEdit && tab === 'services' && (
            <Button size="sm" onClick={openNewEditor}>
              <Plus className="w-4 h-4" />
              Add Service
            </Button>
          )}
        </div>
      </div>

      {tab === 'services' ? (
        <>
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex-1 min-w-[220px]">
              <Input
                placeholder="Search service name or SKU..."
                value={search}
                onChange={(e) => setSearch(e.target.value)}
              />
            </div>
            <label className="flex items-center gap-2 text-xs text-[var(--pos-text-muted)] cursor-pointer">
              <input
                type="checkbox"
                checked={showArchived}
                onChange={(e) => setShowArchived(e.target.checked)}
                className="h-4 w-4 accent-[var(--pos-primary)]"
              />
              Show archived services
            </label>
          </div>

          <DataTable
            rows={filtered}
            rowKey={(s) => s.id}
            columns={[
              {
                key: 'name',
                label: 'Service',
                render: (s) => (
                  <div className="flex items-center gap-2.5">
                    <div className="h-8 w-8 rounded-lg bg-[var(--pos-primary)]/10 text-[var(--pos-primary)] flex items-center justify-center shrink-0">
                      <ServiceIcon name={s.iconName} className="w-4 h-4" />
                    </div>
                    <div>
                      <div className="text-sm font-semibold text-[var(--pos-text)] flex items-center gap-1.5">
                        <span>{s.name}</span>
                        {s.isFavorite && <Star className="w-3 h-3 text-[#854d0e] dark:text-amber-300 fill-current" />}
                      </div>
                      <div className="text-[11px] text-[var(--pos-text-muted)]">
                        {s.sku} · {categories.find((c) => c.id === s.categoryId)?.name || 'Uncategorized'}
                      </div>
                    </div>
                  </div>
                ),
              },
              {
                key: 'method',
                label: 'Pricing Model',
                hideOnMobile: true,
                render: (s) => (
                  <span className="text-xs capitalize text-[var(--pos-text-muted)]">
                    {s.pricingMethod.replace(/_/g, ' ')}
                  </span>
                ),
              },
              {
                key: 'price',
                label: 'Base Rate',
                align: 'right',
                render: (s) => (
                  hasDocumentPricing(s) ? <span>Rates by paper and color</span> : <div className="font-mono-num font-semibold">
                    {formatCurrency(s.basePrice, taxCurr)} / {s.unitLabel}
                    {canEdit && <RateMargin rate={s.basePrice} cost={s.costEstimate} currency={taxCurr} />}
                  </div>
                ),
              },
              {
                key: 'status',
                label: 'Status',
                hideOnMobile: true,
                render: (s) => (
                  <StatusIndicator
                    tone={s.isArchived ? 'neutral' : 'success'}
                    label={s.isArchived ? 'Archived' : 'Active'}
                  />
                ),
              },
              {
                key: 'actions',
                label: 'Actions',
                align: 'right',
                render: (s) =>
                  canEdit ? (
                    <div className="inline-flex items-center gap-1">
                      <button
                        type="button"
                        onClick={() => openEditEditor(s, true)}
                        className="p-1.5 rounded hover:bg-slate-100 dark:hover:bg-slate-800 cursor-pointer"
                        title="Copy service"
                        aria-label={`Copy ${s.name}`}
                      >
                        <Copy className="w-4 h-4" />
                      </button>
                      <button
                        type="button"
                        onClick={() => openEditEditor(s)}
                        className="p-1.5 rounded hover:bg-slate-100 dark:hover:bg-slate-800 cursor-pointer"
                        title="Edit"
                      >
                        <Edit3 className="w-4 h-4" />
                      </button>
                      <button
                        type="button"
                        onClick={() =>
                          void saveService({ ...s, isArchived: !s.isArchived })
                        }
                        className="p-1.5 rounded hover:bg-slate-100 dark:hover:bg-slate-800 cursor-pointer"
                        title={s.isArchived ? 'Restore' : 'Archive'}
                      >
                        <Archive className="w-4 h-4" />
                      </button>
                      <button
                        type="button"
                        onClick={() => void deleteService(s.id)}
                        className="p-1.5 rounded text-[#DC2626] hover:bg-slate-100 dark:hover:bg-slate-800 cursor-pointer"
                        title="Delete"
                      >
                        <Trash2 className="w-4 h-4" />
                      </button>
                    </div>
                  ) : (
                    <span className="text-xs text-[var(--pos-text-muted)]">View only</span>
                  ),
              },
            ]}
          />
        </>
      ) : (
        <Card className="space-y-4">
          {canEdit && (
            <form
              onSubmit={async (e) => {
                e.preventDefault();
                if (!newCategoryName.trim()) return;
                await createCategory(newCategoryName);
                setNewCategoryName('');
              }}
              className="flex gap-2"
            >
              <Input
                placeholder="New category name (e.g. Sublimation)"
                value={newCategoryName}
                onChange={(e) => setNewCategoryName(e.target.value)}
              />
              <Button type="submit">Add Category</Button>
            </form>
          )}
          <div className="divide-y divide-[var(--pos-border)]">
            {categories.map((c) => (
              <div key={c.id} className="py-2.5 flex items-center justify-between">
                <div>
                  <span className="text-sm font-medium text-[var(--pos-text)]">{c.name}</span>
                  <span className="text-xs text-[var(--pos-text-muted)] ml-2">
                    · {services.filter((s) => s.categoryId === c.id).length} service(s)
                  </span>
                </div>
                {canEdit && (
                  <button
                    type="button"
                    onClick={() => void deleteCategory(c.id)}
                    className="p-1.5 rounded text-[#DC2626] hover:bg-slate-100 dark:hover:bg-slate-800 cursor-pointer"
                  >
                    <Trash2 className="w-4 h-4" />
                  </button>
                )}
              </div>
            ))}
          </div>
        </Card>
      )}

      {/* Service Editor Modal */}
      <Modal
        open={editorOpen}
        closeOnBackdrop={false}
        onClose={closeEditor}
        title={editingId ? 'Edit Printing Service' : copySource ? 'Copy Printing Service' : 'New Printing Service'}
        maxWidth="lg"
      >
        <form onSubmit={handleSaveService} className="space-y-4">
          {!editingId && !copySource && !documentRates && (
            <fieldset className="space-y-2 rounded-lg border border-[var(--pos-border)] p-3">
              <legend className="text-xs font-semibold">Start from a service template</legend>
              <div className="flex flex-wrap gap-2">
                {SERVICE_STARTERS.map(starter=>(
                  <Button type="button" key={starter.method} variant="outline" size="sm"
                    disabled={!!editorAction} onClick={()=>applyServiceStarter(starter)}>
                    {starter.label}
                  </Button>
                ))}
              </div>
              <p className="text-xs font-semibold">Original POS templates</p>
              <div className="flex flex-wrap gap-2">
                {SERVICE_BLUEPRINTS.map(template => <Button key={template.id} type="button" variant="outline" size="sm"
                  disabled={!!editorAction} onClick={() => applyOriginalTemplate(template)}>{template.name}</Button>)}
              </div>
              <p className="text-xs text-[var(--pos-text-muted)]">
                Templates supply a structure, not live shop prices. Enter your rates and link actual inventory before checkout.
              </p>
            </fieldset>
          )}
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
            <Input
              label="Service Name"
              value={name}
              onChange={(e) => setName(e.target.value)}
              required
            />
            <Input label="SKU / Barcode" value={sku} onChange={(e) => setSku(e.target.value)} required />
          </div>

          {categories.length === 0 && (
            <section className="space-y-2 rounded-lg border border-[var(--pos-border)] p-3">
              <p className="text-sm font-semibold" role="status">Create your first service category to continue.</p>
              <div className="flex flex-wrap items-end gap-2">
                <div className="min-w-[180px] flex-1">
                  <Input
                    label="First category name"
                    placeholder="e.g. Printing"
                    value={firstCategoryName}
                    onChange={(e) => setFirstCategoryName(e.target.value)}
                    onKeyDown={(e) => {
                      if (e.key === 'Enter') { e.preventDefault(); void addFirstCategory(); }
                    }}
                  />
                </div>
                <Button type="button" variant="secondary" disabled={!firstCategoryName.trim() || !!editorAction}
                  loading={editorAction === 'category'} onClick={() => void addFirstCategory()}>
                  Create Category
                </Button>
              </div>
            </section>
          )}

          <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
            <Select
              label="Category"
              value={categoryAvailable ? categoryId : ''}
              disabled={!categories.length}
              required
              onChange={(e) => setCategoryId(e.target.value)}
              options={[{ value: '', label: 'Choose a category' }, ...categories.map((c) => ({ value: c.id, label: c.name }))]}
            />
            <Select
              label="Pricing Method"
              value={documentRates ? 'per_page' : pricingMethod}
              disabled={documentRates}
              onChange={(e) => setPricingMethod(e.target.value as PricingMethod)}
              options={PRICING_METHODS}
            />
            <Select
              label="Icon"
              value={iconName}
              onChange={(e) => setIconName(e.target.value)}
              options={AVAILABLE_SERVICE_ICONS.map((ic) => ({ value: ic, label: ic }))}
            />
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
            <Input
              label={`Base Price (${taxCurr.currencySymbol})`}
              type="number"
              min="0"
              step="0.01"
              value={documentRates ? '' : basePrice}
              disabled={documentRates}
              onChange={(e) => setBasePrice(e.target.value)}
              required
            />
            <Input
              label="Unit Label"
              placeholder="page, sq ft, pc"
              value={documentRates ? 'page' : unitLabel}
              disabled={documentRates}
              onChange={(e) => setUnitLabel(e.target.value)}
              required
            />
            <Input
              label={`Estimated Cost (${taxCurr.currencySymbol})`}
              type="number"
              min="0"
              step="0.01"
              value={costEstimate}
              onChange={(e) => setCostEstimate(e.target.value)}
            />
          </div>

          {!documentRates && <RateMargin rate={basePrice} cost={costEstimate} currency={taxCurr} />}

          {!documentRates && (
            <fieldset className="space-y-2">
              <legend>Bulk pricing</legend>
              {tiers.map((tier,index)=>(
                <div key={tier.key} className="flex flex-wrap items-end gap-2">
                  {(['minQty','unitPrice'] as const).map(field=>(
                    <Input key={field} type="number" step="any" required
                      label={`${field==='minQty'?'Minimum quantity':'Unit price'} for tier ${index+1}`}
                      value={tier[field]} onChange={event=>{
                        const value=event.target.value;
                        setTiers(rows=>rows.map(row=>row.key===tier.key?{...row,[field]:value}:row));
                      }} />
                  ))}
                  <RateMargin rate={tier.unitPrice} cost={costEstimate} currency={taxCurr} />
                  <button type="button" aria-label={`Remove tier ${index+1}`}
                    onClick={()=>setTiers(rows=>rows.filter(row=>row.key!==tier.key))}>Remove</button>
                </div>
              ))}
              <Button type="button" variant="outline" onClick={()=>{
                const key=nextTierKey.current++;
                setTiers(rows=>[...rows,{key,minQty:'',unitPrice:''}]);
              }}>Add bulk tier</Button>
            </fieldset>
          )}

          {!documentRates && (
            <fieldset className="space-y-3 rounded-lg border border-[var(--pos-border)] p-3" disabled={!!editorAction}>
              <legend className="text-sm font-semibold">Custom service options</legend>
              {optionGroups.map(group=>{
                const patch=(update:(g:GroupDraft)=>GroupDraft)=>setOptionGroups(rows=>rows.map(g=>g.key===group.key?update(g):g));
                return <section key={group.key} className="space-y-2">
                  <Input label={`Group label: ${group.key}`} value={group.label}
                    onChange={e=>{const label=e.target.value;patch(g=>({...g,label}));}} />
                  {group.options.map((option,index)=>(
                    <div key={option.id} className="grid grid-cols-1 sm:grid-cols-3 gap-2">
                      <Input label={`Option ${index+1} name: ${group.key}`} value={option.label}
                        onChange={e=>{const label=e.target.value;patch(g=>({...g,options:g.options.map(o=>o.id===option.id?{...o,label}:o)}));}} />
                      <Input label={`Option ${index+1} price adjustment: ${group.key}`} type="number" step="0.01" value={option.price}
                        onChange={e=>{const price=e.target.value;patch(g=>({...g,options:g.options.map(o=>o.id===option.id?{...o,price}:o)}));}} />
                      <Button type="button" variant="outline" aria-label={`Remove option ${index+1}: ${group.key}`} onClick={()=>patch(g=>{
                        const options=g.options.filter(o=>o.id!==option.id);
                        return {...g,options,defaultOptionId:g.defaultOptionId===option.id ? options[0]?.id ?? '' : g.defaultOptionId};
                      })}>Remove</Button>
                    </div>
                  ))}
                  {!!group.options.length && <Select label={`Default option: ${group.key}`} value={group.defaultOptionId}
                    options={group.options.map((o,i)=>({value:o.id,label:o.label||`Option ${i+1}`}))}
                    onChange={e=>{const id=e.target.value;patch(g=>({...g,defaultOptionId:id}));}} />}
                  <Button type="button" variant="outline" aria-label={`Add option: ${group.key}`} onClick={()=>{
                    // Quotes keep the selected ID; a removed ID must not identify a future option.
                    const nonce=Array.from(crypto.getRandomValues(new Uint8Array(16)),byte=>byte.toString(16).padStart(2,'0')).join('');
                    const id=`option_${nonce}`;
                    patch(g=>({...g,defaultOptionId:g.defaultOptionId||id,options:[...g.options,{id,label:'',price:'0'}]}));
                  }}>Add option</Button>
                  <Button type="button" variant="outline" aria-label={`Remove option group: ${group.key}`}
                    onClick={()=>setOptionGroups(rows=>rows.filter(g=>g.key!==group.key))}>Remove group</Button>
                </section>;
              })}
              {optionGroups.length<OPTION_GROUPS.length && <Select label="Add option group" value=""
                options={[{value:'',label:'Choose an option group'},...OPTION_GROUPS.filter(o=>!optionGroups.some(g=>g.key===o.value))]}
                onChange={e=>{
                  const group=OPTION_GROUPS.find(g=>g.value===e.target.value);
                  if (group) setOptionGroups(rows=>[...rows,{key:group.value,label:group.label,options:[],defaultOptionId:''}]);
                }} />}
              <p className="text-xs text-[var(--pos-text-muted)]">Adjustments are per billed unit. The default is selected in the cashier configurator.</p>
            </fieldset>
          )}

          {!documentRates && pricingMethod === 'formula' && (
            <Input
              label="Custom Pricing Formula"
              placeholder="e.g. base * areaSqFt * copies + designFee"
              hint="Available variables: base, qty, pages, copies, areaSqFt, linearFt, linearMeters, attrDelta, attrMult, designFee, laborFee"
              value={formulaExpression}
              onChange={(e) => setFormulaExpression(e.target.value)}
            />
          )}

          <Input
            label="Description"
            value={description}
            onChange={(e) => setDescription(e.target.value)}
          />

          <fieldset className="space-y-3" disabled={!!editorAction}>
            <legend className="text-sm font-semibold">Inventory consumables (optional)</legend>
            <label className="flex gap-2 items-center text-sm font-medium">
              <input type="checkbox" checked={documentRates} disabled={!documentRates && optionGroups.length>0} onChange={e=>{setDocumentRates(e.target.checked);setEditorError('');}} />
              Price document printing by paper size and color
            </label>
            {documentRates && (
              <section className="space-y-3">
                <p className="text-xs text-[var(--pos-text-muted)]">
                  Matching bond paper comes from Inventory. Record stock in sheets. Set a price per printed page;
                  leave a price blank to hide that choice. The grid replaces base rates and other pricing options.
                  Single-sided printing only. Do not add the same paper below.
                </p>
                {PAPER_SIZES.filter(size => paperOptions(size).length || paperDrafts[size]?.material).map(size => {
                  const row = paperDraft(size);
                  const choices = paperOptions(size);
                  const valid = choices.some(item=>item.id === row.material);
                  return <div key={size} className="grid grid-cols-1 sm:grid-cols-3 gap-2">
                    <Select label={`${size} bond paper`} value={valid ? row.material : ''} onChange={e=>updatePaper(size,{material:e.target.value})}
                      options={[{value:'',label:choices.length ? 'Choose bond paper' : 'Unavailable (relink or clear rates)'},
                        ...choices.map(item=>({value:item.id,label:`${item.name} · ${item.sku}`}))]} />
                    {PRINT_MODES.map(({id,label}) => (
                      <div key={id}><Input label={`${size} ${label} / page`} type="number" step=".01" min=".01" max="1000000"
                        value={row[id]} onChange={e=>updatePaper(size,{[id]:e.target.value})} />
                        <RateMargin rate={row[id]} cost={costEstimate} currency={taxCurr} />
                      </div>
                    ))}
                  </div>;
                })}
                {!PAPER_SIZES.some(size=>paperOptions(size).length) && <p className="text-xs">Add Short, A4, Long, or A3 bond paper in Inventory first.</p>}
              </section>
            )}
            <p className="text-xs text-[var(--pos-text-muted)]">
              Link each material and set the stock used per billable unit of this service.
            </p>
            {consumables.map((row, index) => (
              <div key={row.key} className="grid grid-cols-1 items-end gap-2 sm:grid-cols-[1fr_1fr_auto]">
                <Select
                  id={`consumable-material-${row.key}`}
                  label={`Inventory material ${index + 1}`}
                  value={row.inventoryItemId}
                  onChange={(e) => updateConsumable(row.key, { inventoryItemId: e.target.value })}
                  options={[
                    { value: '', label: 'Choose inventory material' },
                    ...(row.inventoryItemId && !activeMaterials.some((i) => i.id === row.inventoryItemId)
                      ? [{ value: row.inventoryItemId, label: 'Unavailable material (replace or remove)' }] : []),
                    ...activeMaterials.map((i) => ({ value: i.id, label: `${i.name} (${i.unit})` })),
                  ]}
                />
                <Input
                  id={`consumable-quantity-${row.key}`}
                  label={`Quantity per unit ${index + 1}`}
                  type="text"
                  inputMode="decimal"
                  value={row.quantity}
                  onChange={(e) => updateConsumable(row.key, { quantity: e.target.value })}
                />
                <Button type="button" variant="secondary" aria-label={`Remove consumable ${index + 1}`}
                  onClick={() => {
                    setConsumables((rows) => rows.filter((entry) => entry.key !== row.key));
                    setEditorError('');
                  }}>
                  Remove
                </Button>
              </div>
            ))}
            <Button type="button" variant="secondary" disabled={activeMaterials.length === 0} onClick={() => {
              const key = nextConsumableKey.current++;
              setConsumables((rows) => [...rows, { key, inventoryItemId: '', quantity: '1' }]);
              setEditorError('');
            }}>
              Add consumable
            </Button>
            {activeMaterials.length === 0 && (
              <p className="text-xs text-[var(--pos-text-muted)]">Add an active item in Inventory first.</p>
            )}
          </fieldset>

          <div className="grid grid-cols-2 sm:grid-cols-3 gap-2.5 text-xs">
            {[
              { label: 'Show Configurator on Tap', checked: requiresConfiguration, set: setRequiresConfiguration },
              { label: 'Create Production Job', checked: requiresProductionJob, set: setRequiresProductionJob },
              { label: 'Custom Width × Height', checked: allowCustomDimensions, set: setAllowCustomDimensions },
              { label: 'Pages & Copies Controls', checked: allowPagesAndCopies, set: setAllowPagesAndCopies },
              { label: 'Allow Rush Fee', checked: allowRushFee, set: setAllowRushFee },
              { label: 'Pin to Favorites', checked: isFavorite, set: setIsFavorite },
            ].filter(flag => !documentRates || !['Show Configurator on Tap','Custom Width × Height','Pages & Copies Controls'].includes(flag.label)).map((flag) => (
              <label
                key={flag.label}
                className="flex items-center gap-2 p-2.5 rounded-lg border border-[var(--pos-border)] cursor-pointer"
              >
                <input
                  type="checkbox"
                  checked={flag.checked}
                  onChange={(e) => flag.set(e.target.checked)}
                  className="h-4 w-4 accent-[var(--pos-primary)]"
                />
                <span className="text-[var(--pos-text)]">{flag.label}</span>
              </label>
            ))}
          </div>

          {editorError && <p role="alert" className="text-sm text-[#DC2626]">{editorError}</p>}
          <div className="flex justify-end gap-2 pt-2">
            <Button variant="secondary" type="button" disabled={!!editorAction} onClick={closeEditor}>
              Cancel
            </Button>
            <Button type="submit" disabled={!categoryAvailable || !!editorAction} loading={editorAction === 'save'}>Save Service</Button>
          </div>
        </form>
      </Modal>
    </div>
  );
};
