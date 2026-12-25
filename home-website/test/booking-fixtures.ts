import type { CustomerOffer, CustomerOfferVersion, CustomerRequest, CustomerRequestSummary, OfferAcceptance } from "@/lib/api/booking";
import type { CatalogueService, ServiceSummary } from "@/lib/api/catalogue";
import type { CustomerCheckInCode, CustomerVisit, CustomerVisitCompletion, CustomerVisitSummary } from "@/lib/api/fulfilment";
import type { CustomerAgreement, CustomerAgreementSummary } from "@/lib/api/scheduling";

import { NOW } from "./fixtures";
import { cities, subCities } from "./market-fixtures";

/*
 * Requests, offers, orders and visits as the API sends them, with obviously fake values only
 * (AGENTS.md: no personal data in fixtures). Amounts are illustrative (Design §5.2) and come from
 * the "API": the website only formats them.
 */

const at = (minutes: number) => new Date(NOW + minutes * 60_000).toISOString();

export const IDS = {
  request: "01942a10-0000-7a00-8000-000000000101",
  offer: "01942a10-0000-7a00-8000-000000000201",
  agreement: "01942a10-0000-7a00-8000-000000000501",
  invoice: "01942a10-0000-7a00-8000-000000000601",
  visit: "01942a10-0000-7a00-8000-000000000701",
  pastVisit: "01942a10-0000-7a00-8000-000000000702",
  snapshot: "01942a10-0000-7a00-8000-000000000301",
  formVersion: "01a2a96c-a780-7101-8000-000000000001",
} as const;

export const houseCleaning: ServiceSummary = {
  code: "house-cleaning",
  categoryCode: "cleaning",
  riskTier: "standard",
  models: ["ONE_TIME_VISIT", "RECURRING_PLAN"],
  illustrative: true,
  texts: [
    { language: "en", name: "House cleaning", description: "Example description" },
    { language: "am", name: "የቤት ጽዳት", description: "የምሳሌ መግለጫ" },
  ],
};

export const houseCleaningDetail: CatalogueService = {
  ...houseCleaning,
  riskTier: { code: "standard" } as CatalogueService["riskTier"],
  variants: [
    {
      code: "deep",
      texts: [
        { language: "en", name: "Deep clean", description: "Example" },
        { language: "am", name: "ጥልቅ ጽዳት", description: "ምሳሌ" },
      ],
      inclusions: [],
      exclusions: [],
    },
  ],
  inclusions: [],
  exclusions: [],
  zoneIds: [],
};

export const serviceValues = {
  location: "9.0000,38.7500",
  city: cities[0]!.id,
  sub_city: subCities.get(cities[0]!.id)![0]!.id,
  woreda: "03",
  landmark: "Example: behind the example building, blue gate",
};

export const requestUnderReview: CustomerRequest = {
  id: IDS.request,
  reference: "RQ-EXAMPLE1",
  status: "UNDER_REVIEW",
  serviceCode: "house-cleaning",
  variantCode: "deep",
  model: "ONE_TIME_VISIT",
  form: { formVersion: 1, formVersionId: IDS.formVersion, answers: { bedrooms: 3 } },
  serviceAddress: { values: serviceValues },
  preferredSchedule: { type: "ONE_TIME", date: "2027-01-12", startTime: "08:00", durationMinutes: 240 },
  customerNotes: "Example note: please bring a ladder.",
  source: "SELF_SERVICE",
  offerExpectedBy: at(5 * 60 + 30),
  createdAt: at(-60),
  submittedAt: at(-50),
  updatedAt: at(-50),
  lockVersion: 2,
};

export const requestClarification: CustomerRequest = {
  ...requestUnderReview,
  status: "CLARIFICATION_REQUIRED",
  clarification: { message: "Example question: how many bathrooms are there?", requestedAt: at(-30) },
  lockVersion: 3,
};

export const requestOffered: CustomerRequest = { ...requestUnderReview, status: "OFFERED", currentOfferId: IDS.offer, lockVersion: 4 };

export const requestSummaries: CustomerRequestSummary[] = [
  { id: IDS.request, reference: "RQ-EXAMPLE1", status: "OFFERED", serviceCode: "house-cleaning", source: "SELF_SERVICE", createdAt: at(-60), submittedAt: at(-50), currentOfferId: IDS.offer },
  { id: "01942a10-0000-7a00-8000-000000000102", reference: "RQ-EXAMPLE2", status: "DRAFT", serviceCode: "laundry", source: "SELF_SERVICE", createdAt: at(-10) },
];

export const sentVersion: CustomerOfferVersion = {
  version: 2,
  status: "SENT",
  agreementKind: "RECURRING_PLAN",
  serviceCode: "house-cleaning",
  variantCode: "deep",
  schedule: { type: "WEEKLY", startsOn: "2027-01-11", days: ["MONDAY", "WEDNESDAY", "FRIDAY"], startTime: "08:00", durationMinutes: 240, intervalWeeks: 1 },
  timeZone: "Africa/Addis_Ababa",
  form: { formVersion: 1, formVersionId: IDS.formVersion, answers: { bedrooms: 3 } },
  price: {
    snapshotId: IDS.snapshot,
    total: { amount: "8370.00", currency: "ETB" },
    lines: [
      { rule: "base", type: "BASE", labels: [{ language: "en", name: "Deep clean, 4 hours" }, { language: "am", name: "ጥልቅ ጽዳት፣ 4 ሰዓት" }], amount: { amount: "7200.00", currency: "ETB" }, informational: false },
      { rule: "extras", type: "PER_UNIT", labels: [{ language: "en", name: "Extras: fridge" }], quantity: 2, unitAmount: { amount: "300.00", currency: "ETB" }, amount: { amount: "600.00", currency: "ETB" }, informational: false },
      { rule: "service-fee", type: "SURCHARGE", labels: [{ language: "en", name: "Service fee" }], amount: { amount: "120.00", currency: "ETB" }, informational: false },
      { rule: "vat", type: "TAX", labels: [{ language: "en", name: "VAT (illustrative rate)" }], percent: "15", amount: { amount: "450.00", currency: "ETB" }, informational: false },
    ],
    priceBook: { key: "house-cleaning", version: 3 },
    conditions: [],
    pricedAt: at(-20),
  },
  inclusions: [{ code: "kitchen", names: [{ language: "en", name: "Kitchen and living room" }, { language: "am", name: "ኩሽና እና ሳሎን" }] }],
  exclusions: [{ code: "windows-outside", names: [{ language: "en", name: "Outside windows" }] }],
  policies: [
    { kind: "CANCELLATION", key: "house-cleaning.deep", version: 1 },
    { kind: "RESCHEDULING", key: "house-cleaning.deep", version: 1 },
  ],
  providerArrangement: { kind: "TO_BE_ASSIGNED" },
  messageToCustomer: "Example message: we added the fridge as you asked.",
  sentAt: at(-15),
  expiresAt: at(23 * 60),
};

export const offer: CustomerOffer = {
  id: IDS.offer,
  reference: "OF-EXAMPLE1",
  requestId: IDS.request,
  latestVersion: 2,
  acceptableVersion: 2,
  versions: [sentVersion, { ...sentVersion, version: 1, status: "SUPERSEDED", decidedAt: at(-15), expiresAt: at(10 * 60) }],
  createdAt: at(-40),
};

export const expiredOffer: CustomerOffer = {
  ...offer,
  versions: [{ ...sentVersion, status: "EXPIRED", expiresAt: at(-5), decidedAt: at(-5) }],
};
delete (expiredOffer as { acceptableVersion?: number }).acceptableVersion;

export const acceptance: OfferAcceptance = {
  offerId: IDS.offer,
  offerVersion: 2,
  acceptedAt: at(0),
  agreement: { id: IDS.agreement, reference: "OR-EXAMPLE1", kind: "RECURRING_PLAN", status: "AWAITING_PAYMENT" },
  invoice: { id: IDS.invoice, status: "ISSUED", number: "INV-EXAMPLE-1", total: { amount: "8370.00", currency: "ETB" }, balance: { amount: "8370.00", currency: "ETB" }, dueAt: at(24 * 60) },
  paymentDueBy: at(23 * 60),
};

export const agreementSummary: CustomerAgreementSummary = {
  id: IDS.agreement,
  reference: "OR-EXAMPLE1",
  kind: "RECURRING_PLAN",
  status: "ACTIVE",
  serviceCode: "house-cleaning",
  variantCode: "deep",
  role: "PAYER_AND_RECIPIENT",
  createdAt: at(-60 * 24),
  nextOccurrence: { occurrenceId: IDS.visit, status: "PROVIDER_CONFIRMED", startsAt: at(60), endsAt: at(300) },
};

export const agreement: CustomerAgreement = {
  ...agreementSummary,
  offerId: IDS.offer,
  offerVersion: 2,
  timeZone: "Africa/Addis_Ababa",
  schedule: sentVersion.schedule,
  agreedPrice: { amount: "8370.00", currency: "ETB" },
  serviceLocation: { values: serviceValues, zoneId: "01a2a7ec-220b-7d81-a9ce-c1ff83b759d3" },
  statusChangedAt: at(-60 * 24),
};

export const visitSummary: CustomerVisitSummary = {
  occurrenceId: IDS.visit,
  agreementId: IDS.agreement,
  agreementReference: "OR-EXAMPLE1",
  serviceCode: "house-cleaning",
  variantCode: "deep",
  occurrenceStatus: "PROVIDER_CONFIRMED",
  startsAt: at(60),
  endsAt: at(300),
  timeZone: "Africa/Addis_Ababa",
  providers: [{ firstName: "Example", role: "LEAD" }],
  canRate: false,
};

export const pastVisitSummary: CustomerVisitSummary = {
  ...visitSummary,
  occurrenceId: IDS.pastVisit,
  occurrenceStatus: "COMPLETED",
  startsAt: at(-3 * 60 * 24),
  endsAt: at(-3 * 60 * 24 + 240),
  providers: [
    { firstName: "Example", role: "LEAD" },
    { firstName: "Sample", role: "HELPER" },
  ],
  canRate: true,
};

export const visit: CustomerVisit = {
  occurrenceId: IDS.visit,
  agreementId: IDS.agreement,
  occurrenceStatus: "EN_ROUTE",
  startsAt: at(60),
  endsAt: at(300),
  timeZone: "Africa/Addis_Ababa",
  providers: [{ firstName: "Example", role: "LEAD" }],
  completionPhotoConsent: { granted: false },
  rating: { rated: false, canRate: false },
};

export const checkInCode: CustomerCheckInCode = {
  code: "4829",
  qrValue: "Zm9yLWV4YW1wbGVzLW9ubHktZmFrZQ",
  validFrom: at(30),
  validUntil: at(330),
};

export const completedVisit: CustomerVisit = {
  ...visit,
  occurrenceId: IDS.pastVisit,
  occurrenceStatus: "COMPLETED",
  checkIn: { checkedInAt: at(-3 * 60 * 24), method: "CODE" },
  startedAt: at(-3 * 60 * 24 + 5),
  completedAt: at(-3 * 60 * 24 + 235),
  rating: { rated: false, canRate: true, rateBy: at(4 * 60 * 24), aspects: ["punctuality", "quality", "conduct"] },
};

export const completion: CustomerVisitCompletion = {
  occurrenceId: IDS.pastVisit,
  completedAt: at(-3 * 60 * 24 + 235),
  noteForCustomer: "Example note: the fridge is cleaned too.",
  photos: [{ id: "01942a10-0000-7a00-8000-000000000801", contentType: "image/jpeg", url: "https://files.example.test/photo-1.jpg", urlExpiresAt: at(15) }],
};
