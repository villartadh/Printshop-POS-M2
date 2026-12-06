import { createHash, randomUUID } from 'node:crypto';
import type Database from 'better-sqlite3';

export const CUSTOMER_REQUEST_SCHEMA = `
CREATE TABLE IF NOT EXISTS customer_creation_requests (
  mutation_id TEXT PRIMARY KEY,
  actor_id TEXT NOT NULL,
  request_digest TEXT NOT NULL,
  customer_id TEXT NOT NULL UNIQUE REFERENCES customers(id),
  customer_name TEXT NOT NULL,
  created_at TEXT NOT NULL
)`;

export class CustomerCreationError extends Error {
  statusCode: number;
  constructor(statusCode: number, message: string) { super(message); this.statusCode = statusCode; }
}

// Shared server-authoritative operation; never accepts balances, roles, discounts or contact data.
export function createSyncedCustomer(db: Database.Database, actorId: string, input: unknown) {
  if (!/^[!-~]{1,200}$/.test(actorId)) throw new CustomerCreationError(403, 'Invalid customer creation authority');
  const body = input as Record<string, unknown> | null;
  if (!body || typeof body !== 'object' || Array.isArray(body) ||
      Object.keys(body).length !== 2 || typeof body.clientMutationId !== 'string' ||
      !/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/.test(body.clientMutationId) ||
      typeof body.name !== 'string' || !body.name.trim() || body.name.length > 200 || /[\u0000-\u001f\u007f]/.test(body.name))
    throw new CustomerCreationError(400, 'Invalid customer creation request');
  const mutationId = body.clientMutationId, name = body.name.trim();
  const digest = createHash('sha256').update(JSON.stringify([name])).digest('hex');
  return db.transaction(() => {
    const saved = db.prepare('SELECT * FROM customer_creation_requests WHERE mutation_id = ?').get(mutationId) as
      {actor_id:string; request_digest:string; customer_id:string; customer_name:string; created_at:string} | undefined;
    if (saved) {
      if (saved.actor_id !== actorId || saved.request_digest !== digest)
        throw new CustomerCreationError(409, 'Customer creation identity conflict');
      return {status:'duplicate' as const, clientMutationId:mutationId, customer:{id:saved.customer_id,name:saved.customer_name},createdAt:saved.created_at};
    }
    const id = 'cust_' + randomUUID(), now = new Date().toISOString();
    db.prepare('INSERT INTO customers (id,name,created_at) VALUES (?,?,?)').run(id,name,now);
    db.prepare('INSERT INTO customer_creation_requests VALUES (?,?,?,?,?,?)').run(mutationId,actorId,digest,id,name,now);
    return {status:'applied' as const,clientMutationId:mutationId,customer:{id,name},createdAt:now};
  }).immediate();
}
