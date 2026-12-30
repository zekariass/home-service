// Where the checkout is. Every way into paying goes through it, so the rules of the pay flow
// (one Idempotency-Key per request, the earlier-payment warning before a second charge) are in
// one place:
// - the invoice screen's "Pay" (P1.M4's invoice, src/app/(customer)/invoices/[invoiceId].tsx);
// - P1.M2's offer acceptance, which does not exist yet. FOLLOW-UP (P1.M2): after an offer is
//   accepted, open `checkoutHref` with the invoice the acceptance names, as
//   `router.replace(checkoutHref(invoiceId))`, so the back button does not return to the offer.

export function checkoutHref(invoiceId: string) {
  return { pathname: '/checkout/[invoiceId]', params: { invoiceId } } as const;
}

export function invoiceHref(invoiceId: string) {
  return { pathname: '/invoices/[invoiceId]', params: { invoiceId } } as const;
}
