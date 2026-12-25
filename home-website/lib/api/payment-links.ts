import "server-only";

import type { Schema } from "@home-service/api-client";

import type { PaymentAttemptProgress } from "./billing";
import { callApi, type ApiConnection, type ApiResult } from "./http";
import { idPath } from "./ids";
import { websiteServerCredential } from "./website-server";

/*
 * The payment-link operations (billing.yaml "PAYMENT-LINK TOKEN", P1.D1): the checkout a link
 * opens, starting a payment, and following it. The token is a bearer secret for one invoice's
 * checkout, so it travels to the API only in the BODY of a POST, never in a path or query that a
 * log could keep; lib/api/http.ts logs the operation, status and correlation ID only. No X-Market:
 * the link names its market. The website server's credential (X-Service-Key, X-Client-IP) goes
 * with every call, so the API limits each customer, not the website.
 */

export type PaymentLinkCheckout = Schema<"PaymentLinkCheckout">;
export type PaymentLinkAttemptInput = Schema<"PaymentLinkAttemptInput">;

/** billing.yaml PaymentLinkToken: base64url, 43 to 128 characters. */
export const PAYMENT_LINK_TOKEN = /^[A-Za-z0-9_-]{43,128}$/;

export function isPaymentLinkToken(value: unknown): value is string {
  return typeof value === "string" && PAYMENT_LINK_TOKEN.test(value);
}

function requireToken(token: string): void {
  if (!isPaymentLinkToken(token)) throw new Error("Not a payment-link token");
}

export async function getPaymentLinkCheckout(connection: ApiConnection, token: string): Promise<ApiResult<PaymentLinkCheckout>> {
  requireToken(token);
  return callApi(connection, { operation: "getPaymentLinkCheckout", method: "POST", path: "/api/v1/payment-links/checkout", market: null, body: { token }, websiteServer: await websiteServerCredential() });
}

/** Starts an attempt; the Idempotency-Key belongs to the link (billing.yaml RETRY). */
export async function startPaymentLinkAttempt(connection: ApiConnection, input: PaymentLinkAttemptInput, idempotencyKey: string): Promise<ApiResult<PaymentAttemptProgress>> {
  requireToken(input.token);
  return callApi(connection, {
    operation: "startPaymentLinkAttempt",
    method: "POST",
    path: "/api/v1/payment-links/attempts",
    market: null,
    body: input,
    idempotencyKey,
    websiteServer: await websiteServerCredential(),
  });
}

export async function getPaymentLinkAttempt(connection: ApiConnection, token: string, attemptId: string): Promise<ApiResult<PaymentAttemptProgress>> {
  requireToken(token);
  return callApi(connection, {
    operation: "getPaymentLinkAttempt",
    method: "POST",
    path: idPath("/api/v1/payment-links/attempts", attemptId, "/status"),
    market: null,
    body: { token },
    websiteServer: await websiteServerCredential(),
  });
}

/** The customer came back from the gateway's page: only asks for a verify call; idempotent. */
export async function recordPaymentLinkAttemptReturn(connection: ApiConnection, token: string, attemptId: string): Promise<ApiResult<PaymentAttemptProgress>> {
  requireToken(token);
  return callApi(connection, {
    operation: "recordPaymentLinkAttemptReturn",
    method: "POST",
    path: idPath("/api/v1/payment-links/attempts", attemptId, "/return"),
    market: null,
    body: { token },
    websiteServer: await websiteServerCredential(),
  });
}
