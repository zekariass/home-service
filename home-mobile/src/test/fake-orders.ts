// A fake of the customer's orders, visits, invoices and receipts for tests, in the contracts'
// shapes (scheduling.yaml, fulfilment.yaml, billing.yaml: planned operations), plugged into the
// FakeBackend. A test moves a visit through its day (`advance`), and can make the next request
// to a path fail with a status (`failNext`). Ratings follow the contract's Idempotency-Key rules:
// the same key and body get the first answer again, another body with the same key is 422
// `idempotency-key-reused`, and a second rating with a new key is 409. Every name, number and
// amount here is fake (illustrative, Design §5.2).
import type {
  CustomerAgreement,
  CustomerCheckInCode,
  CustomerInvoice,
  CustomerRating,
  CustomerReceipt,
  CustomerVisit,
  CustomerVisitCompletion,
  OccurrenceStatus,
} from '@/orders/orders-api';

import type { FakeRequest } from './fake-backend';
import { jsonResponse } from './test-services';

/** An answer as it comes over the network: a new copy at every read, never the object held here. */
function wire(status: number, body: unknown, headers: Record<string, string> = {}): Response {
  return jsonResponse(status, JSON.stringify(body), headers);
}

export const PLAN_ID = '0195c0de-0000-7000-8000-0000000002a1';
export const VISIT_ID = '0195c0de-0000-7000-8000-0000000003a1';
export const PAST_VISIT_ID = '0195c0de-0000-7000-8000-0000000003a2';
export const INVOICE_ID = '0195c0de-0000-7000-8000-0000000004a1';
export const RECEIPT_ID = '0195c0de-0000-7000-8000-0000000005a1';
/** The fake check-in code. A test asserts it never reaches the cache or a log. */
export const FAKE_CHECK_IN_CODE = '4815';
export const FAKE_QR_VALUE = 'fakeQrValue_0123456789abcdef';

export const testServices = {
  items: [
    {
      code: 'home-cleaning',
      categoryCode: 'cleaning',
      riskTier: 'STANDARD',
      models: ['ONE_TIME', 'RECURRING'],
      illustrative: true,
      texts: [
        { language: 'en', name: 'Home cleaning', description: 'Illustrative.' },
        { language: 'am', name: 'የቤት ጽዳት', description: 'ለማሳያ።' },
      ],
    },
  ],
};

export const testPaymentMethods = {
  items: [
    {
      code: 'fake-wallet',
      group: 'MOBILE_MONEY',
      names: [
        { language: 'en', name: 'Fake wallet' },
        { language: 'am', name: 'የሙከራ ቦርሳ' },
      ],
      customerAction: 'APPROVE_ON_PHONE',
      requiresPhoneNumber: true,
    },
  ],
};

function plan(): CustomerAgreement {
  return {
    id: PLAN_ID,
    reference: 'PL-TEST-0001',
    kind: 'RECURRING_PLAN',
    status: 'ACTIVE',
    serviceCode: 'home-cleaning',
    role: 'PAYER_AND_RECIPIENT',
    timeZone: 'Africa/Addis_Ababa',
    schedule: { type: 'WEEKLY', startsOn: '2027-01-04', days: ['MONDAY', 'THURSDAY'], startTime: '08:00', durationMinutes: 240, intervalWeeks: 1 },
    agreedPrice: { amount: '1250.00', currency: 'ETB' },
    serviceLocation: {
      values: {
        location: '9.0000,38.7500',
        city: '01a2a257-e902-720c-ae6b-21560f08ddbf',
        sub_city: '01a2a7ec-2203-7072-8f15-adc36221eb3e',
        woreda: '03',
        landmark: 'Example: behind the example building',
      },
      zoneId: '0195c0de-0000-7000-8000-0000000006a1',
    },
    nextOccurrence: { occurrenceId: VISIT_ID, status: 'SCHEDULED', startsAt: '2027-01-11T05:00:00Z', endsAt: '2027-01-11T09:00:00Z' },
    createdAt: '2026-12-20T05:00:00Z',
    statusChangedAt: '2026-12-20T05:00:00Z',
  };
}

function visit(): CustomerVisit {
  return {
    occurrenceId: VISIT_ID,
    agreementId: PLAN_ID,
    occurrenceStatus: 'SCHEDULED',
    startsAt: '2027-01-11T05:00:00Z',
    endsAt: '2027-01-11T09:00:00Z',
    timeZone: 'Africa/Addis_Ababa',
    providers: [],
    completionPhotoConsent: { granted: false },
    rating: { rated: false, canRate: false },
  };
}

function invoice(): CustomerInvoice {
  return {
    id: INVOICE_ID,
    number: 'INV-TEST-0001',
    agreementId: PLAN_ID,
    kind: 'PERIOD',
    status: 'PAID',
    periodStartsOn: '2027-01-01',
    periodEndsOn: '2027-01-31',
    issuedAt: '2026-12-28T05:00:00Z',
    dueAt: '2027-01-03T05:00:00Z',
    total: { amount: '10000.00', currency: 'ETB' },
    credited: { amount: '0.00', currency: 'ETB' },
    paid: { amount: '10000.00', currency: 'ETB' },
    balance: { amount: '0.00', currency: 'ETB' },
    lines: [{ lineNumber: 1, item: 'VISIT', quantity: 8, unitAmount: { amount: '1250.00', currency: 'ETB' }, amount: { amount: '10000.00', currency: 'ETB' } }],
    creditNotes: [],
    receipts: [receiptSummary()],
  };
}

function receiptSummary() {
  return {
    id: RECEIPT_ID,
    reference: 'PY-TEST-0001',
    issuedAt: '2026-12-29T07:30:00Z',
    amount: { amount: '10000.00', currency: 'ETB' },
    method: 'fake-wallet',
    paymentStatus: 'SUCCEEDED' as const,
  };
}

function receipt(): CustomerReceipt {
  return {
    ...receiptSummary(),
    methodGroup: 'MOBILE_MONEY',
    confirmedAt: '2026-12-29T07:31:00Z',
    allocations: [{ invoiceId: INVOICE_ID, invoiceNumber: 'INV-TEST-0001', amount: { amount: '10000.00', currency: 'ETB' } }],
  } as CustomerReceipt;
}

export class FakeOrders {
  agreement: CustomerAgreement = plan();
  visit: CustomerVisit = visit();
  invoice: CustomerInvoice = invoice();
  receipt: CustomerReceipt = receipt();
  report: CustomerVisitCompletion | undefined;
  rating: CustomerRating | undefined;
  /** Answer the check-in code with 403, as for a gift's payer. */
  codeForbidden = false;
  codeLockedUntil: string | undefined;
  /** The end of the code's window. */
  codeValidUntil = '2027-01-11T06:00:00Z';
  /** Next answers to give instead of handling the request, by method and path. */
  private readonly failures: { readonly method: string; readonly path: string; readonly status: number; readonly type?: string }[] = [];
  private readonly ratingKeys = new Map<string, { readonly fingerprint: string; readonly status: number; readonly body: unknown }>();
  private ids = 0;

  constructor(private readonly now: () => Date) {}

  /** The next request to this path gets this status (a 5xx without being handled; others as refusals). */
  failNext(method: string, path: string, status: number, type?: string): void {
    this.failures.push({ method, path, status, type });
  }

  /** Moves the visit on, as the provider and the platform would. */
  advance(status: OccurrenceStatus): void {
    const at = this.now().toISOString();
    const lead = { firstName: 'Testa', role: 'LEAD' as const };
    const next: CustomerVisit = { ...this.visit, occurrenceStatus: status };
    if (status !== 'SCHEDULED') {
      next.providers = [lead];
    }
    if (status === 'ARRIVED' || status === 'IN_PROGRESS' || status === 'COMPLETED') {
      next.checkIn = next.checkIn ?? { checkedInAt: at, method: 'CODE' };
    }
    if (status === 'IN_PROGRESS' || status === 'COMPLETED') {
      next.startedAt = next.startedAt ?? at;
    }
    if (status === 'COMPLETED') {
      next.completedAt = next.completedAt ?? at;
      next.rating = { rated: false, canRate: true, rateBy: '2027-01-25T05:00:00Z', aspects: ['punctuality', 'quality', 'conduct'] };
      this.report = { occurrenceId: VISIT_ID, completedAt: next.completedAt, noteForCustomer: 'Kitchen and both bedrooms cleaned.', photos: [] };
    }
    this.visit = next;
  }

  private summary(item: CustomerVisit) {
    return {
      occurrenceId: item.occurrenceId,
      agreementId: PLAN_ID,
      agreementReference: this.agreement.reference,
      serviceCode: this.agreement.serviceCode,
      occurrenceStatus: item.occurrenceStatus,
      startsAt: item.startsAt,
      endsAt: item.endsAt,
      timeZone: item.timeZone,
      providers: item.providers,
      canRate: item.rating.canRate,
    };
  }

  private problem(status: number, type?: string): Response {
    return wire(status, { title: 'Problem', status, correlationId: 'fake-correlation-id', ...(type === undefined ? {} : { type }) });
  }

  /** Answers the paths of these operations, or undefined for any other path. */
  handle(request: FakeRequest, query: URLSearchParams, signedIn: boolean): Response | undefined {
    const { method, path } = request;
    if (method === 'GET' && path === '/api/v1/markets/ET/catalogue/services') return wire(200, testServices);
    if (method === 'GET' && path === '/api/v1/markets/ET/payment-methods') return wire(200, testPaymentMethods);
    if (!/^\/api\/v1\/(agreements|visits|invoices|receipts)(\/|$)/.test(path)) return undefined;
    if (!signedIn) return this.problem(401);
    const failure = this.failures.findIndex((item) => item.method === method && item.path === path);
    if (failure >= 0) {
      const { status, type } = this.failures.splice(failure, 1)[0];
      return this.problem(status, type);
    }
    const visitPath = `/api/v1/visits/${VISIT_ID}`;
    if (method === 'GET' && path === '/api/v1/agreements') return wire(200, { items: [this.summaryOfAgreement()] });
    if (method === 'GET' && path === `/api/v1/agreements/${PLAN_ID}`) return wire(200, this.agreement);
    if (method === 'GET' && path === '/api/v1/visits') {
      const upcoming = query.get('period') === 'UPCOMING';
      const live = !['COMPLETED', 'MISSED', 'NO_ACCESS', 'SKIPPED', 'RESCHEDULED', 'CANCELLED'].includes(this.visit.occurrenceStatus);
      return wire(200, { items: upcoming === live ? [this.summary(this.visit)] : [] });
    }
    if (method === 'GET' && path === visitPath) return wire(200, this.visit);
    if (method === 'GET' && path === `${visitPath}/check-in-code`) {
      if (this.codeForbidden) return this.problem(403);
      if (this.visit.occurrenceStatus !== 'PROVIDER_CONFIRMED' && this.visit.occurrenceStatus !== 'EN_ROUTE') {
        return this.problem(409, 'urn:home-service:problem:fulfilment-state-conflict');
      }
      const code: CustomerCheckInCode = {
        code: FAKE_CHECK_IN_CODE,
        qrValue: FAKE_QR_VALUE,
        validFrom: '2027-01-11T04:30:00Z',
        validUntil: this.codeValidUntil,
        ...(this.codeLockedUntil === undefined ? {} : { lockedUntil: this.codeLockedUntil }),
      };
      return wire(200, code, { 'Cache-Control': 'no-store' });
    }
    if (method === 'GET' && path === `${visitPath}/completion`) {
      return this.report === undefined ? this.problem(409, 'urn:home-service:problem:fulfilment-state-conflict') : wire(200, this.report);
    }
    if (method === 'POST' && path === `${visitPath}/completion-confirmation`) {
      if (this.visit.occurrenceStatus !== 'COMPLETED') return this.problem(409, 'urn:home-service:problem:fulfilment-state-conflict');
      this.visit = { ...this.visit, completionConfirmedAt: this.visit.completionConfirmedAt ?? this.now().toISOString() };
      return wire(200, this.visit);
    }
    if (method === 'POST' && path === `${visitPath}/rating`) return this.rate(request);
    if (method === 'GET' && path === '/api/v1/invoices') {
      const { lines: _lines, creditNotes: _notes, receipts: _receipts, ...summary } = this.invoice;
      return wire(200, { items: [summary] });
    }
    if (method === 'GET' && path === `/api/v1/invoices/${INVOICE_ID}`) return wire(200, this.invoice);
    if (method === 'GET' && path === '/api/v1/receipts') return wire(200, { items: [receiptSummary()] });
    if (method === 'GET' && path === `/api/v1/receipts/${RECEIPT_ID}`) return wire(200, this.receipt);
    return this.problem(404);
  }

  private summaryOfAgreement() {
    const { id, reference, kind, status, serviceCode, role, createdAt, nextOccurrence } = this.agreement;
    return { id, reference, kind, status, serviceCode, role, createdAt, ...(nextOccurrence === undefined ? {} : { nextOccurrence }) };
  }

  private rate(request: FakeRequest): Response {
    const key = request.headers['idempotency-key'];
    if (key === undefined || !/^[A-Za-z0-9-]{16,64}$/.test(key)) return this.problem(400);
    const fingerprint = JSON.stringify(request.body);
    const kept = this.ratingKeys.get(key);
    if (kept !== undefined) {
      return kept.fingerprint === fingerprint ? wire(kept.status, kept.body) : this.problem(422, 'urn:home-service:problem:idempotency-key-reused');
    }
    const keep = (status: number, body: unknown) => {
      this.ratingKeys.set(key, { fingerprint, status, body });
      return wire(status, body);
    };
    if (!this.visit.rating.canRate || this.rating !== undefined) {
      const body = { title: 'Problem', status: 409, type: 'urn:home-service:problem:fulfilment-state-conflict', correlationId: 'fake-correlation-id' };
      return keep(409, body);
    }
    const input = (request.body ?? {}) as { overall?: number; aspects?: { code: string; score: number }[]; feedback?: string };
    if (typeof input.overall !== 'number' || input.overall < 1 || input.overall > 5 || (input.feedback !== undefined && Array.from(input.feedback).length > 1000)) {
      return keep(422, { title: 'Problem', status: 422, correlationId: 'fake-correlation-id', errors: [{ pointer: '/overall', code: 'invalid' }] });
    }
    this.ids += 1;
    this.rating = {
      id: `0195c0de-0000-7000-8000-0000000007${String(this.ids).padStart(2, '0')}`,
      occurrenceId: VISIT_ID,
      overall: input.overall,
      aspects: input.aspects ?? [],
      ...(input.feedback === undefined ? {} : { feedback: input.feedback }),
      submittedAt: this.now().toISOString(),
    } as CustomerRating;
    this.visit = { ...this.visit, rating: { ...this.visit.rating, rated: true, canRate: false } };
    return keep(201, this.rating);
  }
}
