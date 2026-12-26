import { ApiError } from '@/api/client';

import { checked, isInvoice, isVisit, pageOf, isVisitSummary } from '../guards';

const visit = {
  occurrenceId: '0195c0de-0000-7000-8000-0000000003a1',
  occurrenceStatus: 'PROVIDER_CONFIRMED',
  startsAt: '2027-01-11T05:00:00Z',
  endsAt: '2027-01-11T09:00:00Z',
  timeZone: 'Africa/Addis_Ababa',
  providers: [{ firstName: 'Testa', role: 'LEAD' }],
  completionPhotoConsent: { granted: false },
  rating: { rated: false, canRate: false },
};

describe('answer checks', () => {
  it('accepts an answer in the contract shape', async () => {
    await expect(checked(Promise.resolve(visit), isVisit, 'getMyVisit')).resolves.toBe(visit);
    expect(pageOf(isVisitSummary)({ items: [visit], nextCursor: 'abc' })).toBe(true);
  });

  it('refuses a status this version does not know, a missing rating, and an amount sent as a number', async () => {
    expect(isVisit({ ...visit, occurrenceStatus: 'TELEPORTED' })).toBe(false);
    expect(isVisit({ ...visit, rating: undefined })).toBe(false);
    const money = { amount: '1.00', currency: 'ETB' };
    const invoice = {
      id: 'i',
      number: 'INV-1',
      agreementId: 'a',
      kind: 'PERIOD',
      status: 'PAID',
      issuedAt: '2026-12-28T05:00:00Z',
      total: money,
      credited: money,
      paid: money,
      balance: money,
      lines: [],
      creditNotes: [],
      receipts: [],
    };
    expect(isInvoice(invoice)).toBe(true);
    expect(isInvoice({ ...invoice, total: { amount: 1, currency: 'ETB' } })).toBe(false);
    const error = await checked(Promise.resolve({ ...visit, providers: 'none' }), isVisit, 'getMyVisit').catch((caught: unknown) => caught);
    expect(error).toBeInstanceOf(ApiError);
    expect((error as ApiError).kind).toBe('invalid-response');
    // The message names the operation only, never the answer.
    expect((error as ApiError).message).not.toContain('Testa');
  });
});
