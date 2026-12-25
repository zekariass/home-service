/*
 * The billing module's problem types (billing.yaml "Problems"). Apart from lib/api/billing.ts,
 * which is server-only, so the forms' result mapping can use them too.
 */
export const BILLING_PROBLEMS = {
  stateConflict: "urn:home-service:problem:payment-state-conflict",
  inProgress: "urn:home-service:problem:payment-in-progress",
  earlierAwaiting: "urn:home-service:problem:earlier-payment-awaiting",
  amountChanged: "urn:home-service:problem:payment-amount-changed",
  attemptsExhausted: "urn:home-service:problem:payment-attempts-exhausted",
  gatewayUnavailable: "urn:home-service:problem:payment-gateway-unavailable",
  linkExpired: "urn:home-service:problem:payment-link-expired",
} as const;
