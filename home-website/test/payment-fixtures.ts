import type { Checkout, CustomerInvoice, CustomerInvoiceSummary, CustomerPaymentAttempt, CustomerReceipt, PaymentAttemptProgress, PaymentMethod } from "@/lib/api/billing";

import { NOW } from "./fixtures";

/*
 * Invoices, checkouts, payment attempts and receipts as the API sends them, with obviously fake
 * values only (AGENTS.md: no personal data). Amounts are illustrative (Design §5.2) and come from the
 * "API": the website only formats them. Method names follow billing.yaml's fake gateway examples.
 */

const at = (seconds: number) => new Date(NOW + seconds * 1000).toISOString();

export const PAY_IDS = {
  invoice: "01942a10-0000-7a00-8000-000000000601",
  agreement: "01942a10-0000-7a00-8000-000000000501",
  attempt: "01942a10-0000-7a00-8000-000000000801",
  failedAttempt: "01942a10-0000-7a00-8000-000000000802",
  receipt: "01942a10-0000-7a00-8000-000000000901",
} as const;

export const wallet: PaymentMethod = {
  code: "fake-wallet",
  group: "MOBILE_MONEY",
  names: [
    { language: "am", name: "የሙከራ ዋሌት" },
    { language: "en", name: "Example wallet (fake)" },
  ],
  iconUrl: "https://static.example.test/payment-methods/fake-wallet.svg",
  customerAction: "APPROVE_ON_PHONE",
  requiresPhoneNumber: true,
  customerActionTimeoutSeconds: 300,
};

export const card: PaymentMethod = {
  code: "fake-card",
  group: "CARD",
  names: [
    { language: "am", name: "የሙከራ ካርድ" },
    { language: "en", name: "Example card (fake)" },
  ],
  customerAction: "REDIRECT",
  requiresPhoneNumber: false,
};

export const methods = [card, wallet];

const money = (amount: string) => ({ amount, currency: "ETB" });

export const invoiceSummary: CustomerInvoiceSummary = {
  id: PAY_IDS.invoice,
  number: "INV-EXAMPLE-0001",
  agreementId: PAY_IDS.agreement,
  kind: "PERIOD",
  status: "DUE",
  periodStartsOn: "2027-01-01",
  periodEndsOn: "2027-01-31",
  issuedAt: "2027-01-01T06:00:00Z",
  dueAt: "2027-01-08T06:00:00Z",
  total: money("8370.00"),
  credited: money("0.00"),
  paid: money("0.00"),
  balance: money("8370.00"),
};

export const paidInvoiceSummary: CustomerInvoiceSummary = {
  id: "01942a10-0000-7a00-8000-000000000602",
  number: "INV-EXAMPLE-0000",
  agreementId: PAY_IDS.agreement,
  kind: "ADDITIONAL",
  status: "PAID",
  issuedAt: "2026-12-20T06:00:00Z",
  total: money("450.00"),
  credited: money("0.00"),
  paid: money("450.00"),
  balance: money("0.00"),
};

const lines = [
  { lineNumber: 1, item: "VISIT" as const, quantity: 4, unitAmount: money("2000.00"), amount: money("8000.00") },
  { lineNumber: 2, item: "OVERTIME" as const, quantity: 1, unitAmount: money("370.00"), amount: money("370.00") },
];

export const invoice: CustomerInvoice = {
  ...invoiceSummary,
  lines,
  creditNotes: [],
  receipts: [],
};

export const attempt: CustomerPaymentAttempt = {
  id: PAY_IDS.attempt,
  status: "AWAITING_CUSTOMER_ACTION",
  method: "fake-wallet",
  customerAction: "APPROVE_ON_PHONE",
  amount: money("8370.00"),
  phoneNumberMasked: "+**********12",
  customerActionExpiresAt: at(272),
  createdAt: at(-28),
};

export const failedAttempt: CustomerPaymentAttempt = {
  id: PAY_IDS.failedAttempt,
  status: "FAILED",
  method: "fake-card",
  customerAction: "REDIRECT",
  amount: money("8370.00"),
  failureReason: "DECLINED",
  createdAt: at(-3600),
};

export const checkout: Checkout = {
  marketCode: "ET",
  invoice: { id: PAY_IDS.invoice, number: "INV-EXAMPLE-0001", kind: "PERIOD", status: "DUE", total: money("8370.00"), balance: money("8370.00"), dueAt: "2027-01-08T06:00:00Z", lines },
  state: "PAYABLE",
  amountToPay: money("8370.00"),
  attempts: [failedAttempt],
  methods,
};

export const checkoutInProgress: Checkout = { ...checkout, state: "IN_PROGRESS", attempts: [attempt, failedAttempt], pollAfterSeconds: 5 };

export const progress = (change: Partial<CustomerPaymentAttempt>, rest: Partial<Omit<PaymentAttemptProgress, "attempt">> = {}): PaymentAttemptProgress => {
  const merged = { ...attempt, ...change };
  const final = !["CREATED", "AWAITING_CUSTOMER_ACTION", "PROCESSING", "VERIFICATION_PENDING"].includes(merged.status);
  return { attempt: merged, checkoutState: merged.status === "SUCCEEDED" ? "PAID" : final ? "PAYABLE" : "IN_PROGRESS", ...(final ? {} : { pollAfterSeconds: 5 }), ...rest };
};

export const receipt: CustomerReceipt = {
  id: PAY_IDS.receipt,
  reference: "RC-4F7K-2M9X",
  issuedAt: "2027-01-05T06:59:00Z",
  amount: money("450.00"),
  method: "fake-wallet",
  methodGroup: "MOBILE_MONEY",
  paymentStatus: "SUCCEEDED",
  confirmedAt: "2027-01-05T06:58:30Z",
  allocations: [{ invoiceId: paidInvoiceSummary.id, invoiceNumber: "INV-EXAMPLE-0000", amount: money("450.00") }],
};
