const cardPrefix = 'PSPOS:LOYALTY:1:';
const customerIdPattern = /^[A-Za-z0-9_-]{1,100}$/;

export function loyaltyCardCode(customerId: string): string {
  if (!customerIdPattern.test(customerId)) throw new Error('This customer does not have a printable member code.');
  return cardPrefix + customerId;
}

export function customerIdFromLoyaltyCard(value: string): string | null {
  const code = value.trim();
  if (!code.startsWith(cardPrefix)) return null;
  const id = code.slice(cardPrefix.length);
  return customerIdPattern.test(id) ? id : null;
}
