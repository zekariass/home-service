import { ApiError } from '@/api/client';

import { checked, isInvoice, isReceipt, isVisit, pageOf, isVisitSummary } from '../guards';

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

// Review of PR #85: every field the screens show is checked, so a malformed answer is refused
// rather than shown half-empty.
describe('invoice and receipt details', () => {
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
    lines: [{ lineNumber: 1, item: 'Home cleaning', quantity: 1, unitAmount: money, amount: money }],
    creditNotes: [{ id: 'c', number: 'CN-1', reason: 'Visit missed', amount: money }],
    receipts: [],
  };

  it('needs each line number and each credit note ID and reason', () => {
    expect(isInvoice(invoice)).toBe(true);
    expect(isInvoice({ ...invoice, lines: [{ ...invoice.lines[0], lineNumber: '1' }] })).toBe(false);
    expect(isInvoice({ ...invoice, creditNotes: [{ ...invoice.creditNotes[0], id: undefined }] })).toBe(false);
    expect(isInvoice({ ...invoice, creditNotes: [{ ...invoice.creditNotes[0], reason: 7 }] })).toBe(false);
  });

  const receipt = {
    id: 'r',
    reference: 'PAY-1',
    issuedAt: '2026-12-28T05:00:00Z',
    method: 'telebirr',
    paymentStatus: 'SUCCEEDED',
    amount: money,
    confirmedAt: '2026-12-28T05:00:00Z',
    allocations: [{ invoiceId: 'i', invoiceNumber: 'INV-1', amount: money }],
  };

  it('accepts a receipt without the seller and tax lines, and one with them well formed', () => {
    expect(isReceipt(receipt)).toBe(true);
    expect(
      isReceipt({
        ...receipt,
        number: 'RC-1',
        seller: { legalName: 'Example Services PLC', taxRegistrationNumber: '0000000000' },
        taxLines: [{ taxCode: 'VAT', ratePercent: '15', taxableAmount: money, amount: money }],
      }),
    ).toBe(true);
  });

  it('refuses a malformed seller or tax line', () => {
    expect(isReceipt({ ...receipt, seller: { legalName: 'Example Services PLC' } })).toBe(false);
    expect(isReceipt({ ...receipt, seller: 'Example Services PLC' })).toBe(false);
    expect(isReceipt({ ...receipt, taxLines: {} })).toBe(false);
    expect(isReceipt({ ...receipt, taxLines: [{ taxCode: 'VAT', ratePercent: 15, taxableAmount: money, amount: money }] })).toBe(false);
    expect(isReceipt({ ...receipt, taxLines: [{ taxCode: 'VAT', ratePercent: '15', taxableAmount: money, amount: { amount: 1, currency: 'ETB' } }] })).toBe(false);
  });
});
