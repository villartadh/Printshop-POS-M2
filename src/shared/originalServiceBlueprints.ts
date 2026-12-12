import type { BulkTier, PricingMethod, ServiceAttributeGroup } from './types.ts';

// Source: Printshop-POS 0b51c2c, src/shared/serviceTemplates.ts.
// Monetary figures here are reference examples, never assigned to a live draft.
export interface ServiceBlueprint {
  id: string;
  name: string;
  tagline: string;
  categoryKeyword: string;
  skuPrefix: string;
  iconName: string;
  pricingMethod: PricingMethod;
  basePrice: number;
  unitLabel: string;
  costEstimate: number;
  requiresConfiguration: boolean;
  requiresProductionJob: boolean;
  allowCustomDimensions: boolean;
  allowPagesAndCopies: boolean;
  allowRushFee: boolean;
  rushFeePercent: number;
  defaultDesignFee: number;
  formulaExpression?: string;
  bulkTiers: BulkTier[];
  attributeGroups: ServiceAttributeGroup[];
}

export const SERVICE_BLUEPRINTS: ServiceBlueprint[] = [
  {
    id: 'bp-document-print',
    name: 'Document Print',
    tagline: 'Pages & copies, paper sizes, stock weights, duplex multiplier & volume breaks',
    categoryKeyword: 'print',
    skuPrefix: 'DOC-PRT',
    iconName: 'Printer',
    pricingMethod: 'per_page',
    basePrice: 5,
    unitLabel: 'page',
    costEstimate: 1.5,
    requiresConfiguration: true,
    requiresProductionJob: false,
    allowCustomDimensions: false,
    allowPagesAndCopies: true,
    allowRushFee: true,
    rushFeePercent: 25,
    defaultDesignFee: 0,
    bulkTiers: [
      { minQty: 50, unitPrice: 4 },
      { minQty: 200, unitPrice: 3 },
    ],
    attributeGroups: [
      {
        key: 'paperSize',
        label: 'Paper Size',
        defaultOptionId: 'a4',
        options: [
          { id: 'short', label: 'Short / Letter', priceDelta: 0 },
          { id: 'a4', label: 'A4', priceDelta: 0 },
          { id: 'long', label: 'Long / Legal', priceDelta: 1.5 },
          { id: 'a3', label: 'A3', priceDelta: 10 },
        ],
      },
      {
        key: 'sides',
        label: 'Print Sides',
        defaultOptionId: 'single',
        options: [
          { id: 'single', label: 'Single-sided', priceDelta: 0, priceMultiplier: 1 },
          { id: 'double', label: 'Back-to-back', priceDelta: 0, priceMultiplier: 1.8 },
        ],
      },
    ],
  },
  {
    id: 'bp-large-format',
    name: 'Large-Format Signage',
    tagline: 'Custom width × height in ft/in/cm/m, material weight, finishing & job order',
    categoryKeyword: 'signage',
    skuPrefix: 'SGN-FMT',
    iconName: 'Image',
    pricingMethod: 'per_sqft',
    basePrice: 28,
    unitLabel: 'sq ft',
    costEstimate: 9.5,
    requiresConfiguration: true,
    requiresProductionJob: true,
    allowCustomDimensions: true,
    allowPagesAndCopies: false,
    allowRushFee: true,
    rushFeePercent: 30,
    defaultDesignFee: 150,
    bulkTiers: [{ minQty: 100, unitPrice: 22 }],
    attributeGroups: [
      {
        key: 'materialType',
        label: 'Material Grade',
        defaultOptionId: 'standard_13oz',
        options: [
          { id: 'eco_10oz', label: '10oz Economy', priceDelta: -3 },
          { id: 'standard_13oz', label: '13oz Heavy Duty', priceDelta: 0 },
          { id: 'blackout_15oz', label: '15oz Blackout', priceDelta: 8 },
        ],
      },
      {
        key: 'finishing',
        label: 'Finishing',
        defaultOptionId: 'eyelets',
        options: [
          { id: 'trim', label: 'Flush Trim Only', priceDelta: 0 },
          { id: 'eyelets', label: 'Seam + Eyelets', priceDelta: 0 },
          { id: 'pole_pocket', label: 'Pole Pockets', priceDelta: 5 },
        ],
      },
    ],
  },
  {
    id: 'bp-merch-sublimation',
    name: 'Merch & Sublimation',
    tagline: 'Tiered bulk volume discounts, variant options, design fee & production tracking',
    categoryKeyword: 'merch',
    skuPrefix: 'MRC-SUB',
    iconName: 'Tag',
    pricingMethod: 'tiered_bulk',
    basePrice: 120,
    unitLabel: 'pc',
    costEstimate: 48,
    requiresConfiguration: true,
    requiresProductionJob: true,
    allowCustomDimensions: false,
    allowPagesAndCopies: false,
    allowRushFee: true,
    rushFeePercent: 30,
    defaultDesignFee: 100,
    bulkTiers: [
      { minQty: 10, unitPrice: 105 },
      { minQty: 25, unitPrice: 92 },
      { minQty: 50, unitPrice: 80 },
    ],
    attributeGroups: [
      {
        key: 'printPlacement',
        label: 'Print Coverage',
        defaultOptionId: 'front_only',
        options: [
          { id: 'front_only', label: 'Single Side', priceDelta: 0 },
          { id: 'front_back', label: 'Front & Back', priceDelta: 35 },
          { id: 'all_over', label: 'Full Wrap', priceDelta: 60 },
        ],
      },
    ],
  },
  {
    id: 'bp-photo-package',
    name: 'Photo & ID Package',
    tagline: 'Fixed set or per-photo sizes with digital soft-copy & bulk set pricing',
    categoryKeyword: 'photo',
    skuPrefix: 'PHO-PKG',
    iconName: 'Camera',
    pricingMethod: 'per_set',
    basePrice: 60,
    unitLabel: 'set',
    costEstimate: 10,
    requiresConfiguration: true,
    requiresProductionJob: false,
    allowCustomDimensions: false,
    allowPagesAndCopies: false,
    allowRushFee: false,
    rushFeePercent: 0,
    defaultDesignFee: 0,
    bulkTiers: [{ minQty: 10, unitPrice: 50 }],
    attributeGroups: [
      {
        key: 'paperSize',
        label: 'Package Option',
        defaultOptionId: 'std_set',
        options: [
          { id: 'std_set', label: 'Standard Set', priceDelta: 0 },
          { id: 'combo_set', label: 'Combo + Extra Copies', priceDelta: 30 },
          { id: 'soft_copy', label: 'With Soft Copy', priceDelta: 20 },
        ],
      },
      {
        key: 'paperType',
        label: 'Finish',
        defaultOptionId: 'glossy',
        options: [
          { id: 'glossy', label: 'High Gloss', priceDelta: 0 },
          { id: 'satin', label: 'Satin / Matte', priceDelta: 10 },
        ],
      },
    ],
  },
  {
    id: 'bp-finishing-addon',
    name: 'Finishing & Binding',
    tagline: 'Lamination, spiral/thermal binding, cutting & post-press finishing',
    categoryKeyword: 'finishing',
    skuPrefix: 'FIN-SVC',
    iconName: 'Layers',
    pricingMethod: 'per_piece',
    basePrice: 35,
    unitLabel: 'pc',
    costEstimate: 8,
    requiresConfiguration: true,
    requiresProductionJob: false,
    allowCustomDimensions: false,
    allowPagesAndCopies: false,
    allowRushFee: true,
    rushFeePercent: 20,
    defaultDesignFee: 0,
    bulkTiers: [{ minQty: 20, unitPrice: 28 }],
    attributeGroups: [
      {
        key: 'finishing',
        label: 'Finishing Spec',
        defaultOptionId: 'standard',
        options: [
          { id: 'standard', label: 'Standard Finish', priceDelta: 0 },
          { id: 'heavy', label: 'Heavy Duty / Thick', priceDelta: 15 },
        ],
      },
    ],
  },
  {
    id: 'bp-custom-formula',
    name: 'Custom Formula Job',
    tagline: 'Dynamic math formula combining dimensions, attributes & quantity',
    categoryKeyword: 'signage',
    skuPrefix: 'FRM-JOB',
    iconName: 'Sparkles',
    pricingMethod: 'formula',
    basePrice: 35,
    unitLabel: 'job',
    costEstimate: 12,
    requiresConfiguration: true,
    requiresProductionJob: true,
    allowCustomDimensions: true,
    allowPagesAndCopies: false,
    allowRushFee: true,
    rushFeePercent: 25,
    defaultDesignFee: 100,
    formulaExpression: '((base + attrDelta) * attrMult) * areaSqFt * qty',
    bulkTiers: [],
    attributeGroups: [
      {
        key: 'laminate',
        label: 'Protective Laminate',
        defaultOptionId: 'none',
        options: [
          { id: 'none', label: 'No Laminate', priceDelta: 0, priceMultiplier: 1 },
          { id: 'matte_lam', label: 'Matte UV Laminate', priceDelta: 10, priceMultiplier: 1 },
          { id: 'die_cut', label: 'Custom Die-Cut', priceDelta: 0, priceMultiplier: 1.25 },
        ],
      },
    ],
  },
];
