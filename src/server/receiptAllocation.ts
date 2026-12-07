import {randomBytes} from 'node:crypto';

const MAX_ATTEMPTS = 8;

/** Call within the same immediate SQLite transaction that inserts the receipt. */
export function allocateReceiptNumber(
  type: 'sale' | 'quotation' | 'held',
  supplied: string | undefined,
  exists: (receipt: string) => boolean,
  now = new Date(),
  suffix = () => randomBytes(6).toString('hex').toUpperCase(),
): string {
  if (supplied) {
    if (exists(supplied)) {
      throw Object.assign(new Error('Receipt number already exists.'), {statusCode: 409});
    }
    return supplied;
  }

  const kind = type === 'quotation' ? 'QT' : type === 'held' ? 'HLD' : 'OR';
  const prefix = `${kind}-${now.toISOString().slice(2, 10).replace(/-/g, '')}`;
  for (let attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
    const receipt = `${prefix}-${suffix()}`;
    if (!exists(receipt)) return receipt;
  }
  throw Object.assign(new Error('Could not allocate a receipt number. Retry the same transaction.'), {statusCode: 503});
}
