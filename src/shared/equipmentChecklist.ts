export type ChecklistEntry = {
  id: string;
  name: string;
  kind: 'equipment' | 'supply';
  ready: boolean;
};
export type EquipmentChecklist = { revision: string; entries: ChecklistEntry[] };
export const CHECKLIST_LIMIT = 100;
export const CHECKLIST_NAME_LIMIT = 100;
export const EQUIPMENT_CHECKLIST_URL = '/api/equipment-checklist';
