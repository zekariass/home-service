import "server-only";

import type { Schema } from "@home-service/api-client";
import { cacheLife } from "next/cache";

import { PAGE_SIZE } from "./booking";
import { apiBaseUrl } from "./config";
import type { CustomerCaller } from "./customer";
import { callApi, type ApiConnection, type ApiResult } from "./http";
import { idPath, queryOf } from "./ids";
import { websiteServerCredential } from "./website-server";

/*
 * The billing module's operations for the signed-in customer (contracts/openapi/modules/
 * billing.yaml): their invoices and receipts, and paying an invoice (checkout, payment attempts).
 *
 * Implemented by P1.D1: listMarketPaymentMethods, getMyInvoiceCheckout, startMyPaymentAttempt,
 * getMyPaymentAttempt, recordMyPaymentAttemptReturn. `x-implementation: planned` (built against
 * the contract and its mock server): listMyInvoices, getMyInvoice, listMyReceipts, getMyReceipt.
 *
 * The checkout operations carry the website's X-Service-Key and the customer's X-Client-IP
 * (lib/api/website-server.ts) next to the access token, as the contract asks of the website's
 * server. A phone number goes to the API in the start's body only; a gateway's checkout URL and the
 * masked phone number come back in answers that are never logged (lib/api/http.ts logs only the
 * operation, status and correlation ID) and never cached (every page here is per request).
 */

export type CustomerInvoice = Schema<"CustomerInvoice">;
export type CustomerInvoiceSummary = Schema<"CustomerInvoiceSummary">;
export type CustomerInvoicePage = Schema<"CustomerInvoicePage">;
export type InvoiceStatus = Schema<"InvoiceStatus">;
export type InvoiceItem = Schema<"InvoiceItem">;
export type CustomerReceipt = Schema<"CustomerReceipt">;
export type CustomerReceiptSummary = Schema<"CustomerReceiptSummary">;
export type CustomerReceiptPage = Schema<"CustomerReceiptPage">;
export type ReceiptPaymentStatus = Schema<"ReceiptPaymentStatus">;
export type Checkout = Schema<"Checkout">;
export type CheckoutState = Schema<"CheckoutState">;
export type NotPayableReason = Schema<"NotPayableReason">;
export type PaymentMethod = Schema<"PaymentMethod">;
export type PaymentMethodGroup = Schema<"PaymentMethodGroup">;
export type CustomerPaymentAttempt = Schema<"CustomerPaymentAttempt">;
export type PaymentAttemptProgress = Schema<"PaymentAttemptProgress">;
export type PaymentStatus = Schema<"PaymentStatus">;
export type PaymentFailureReason = Schema<"PaymentFailureReason">;
export type CustomerPaymentAttemptInput = Schema<"CustomerPaymentAttemptInput">;

export { BILLING_PROBLEMS } from "./billing-problems";

/** billing.yaml InvoiceStatusFilter: the invoices still to pay ("To pay", Figma 40:1379). */
export const INVOICE_STATUSES_TO_PAY = ["ISSUED", "DUE", "OVERDUE", "PARTLY_PAID"] as const satisfies readonly InvoiceStatus[];

export function listMyInvoices(caller: CustomerCaller, options: { readonly statuses?: readonly InvoiceStatus[]; readonly cursor?: string | null }): Promise<ApiResult<CustomerInvoicePage>> {
  const statuses = options.statuses ?? [];
  if (statuses.includes("DRAFT")) throw new Error("DRAFT is not a filter");
  return callApi(caller.connection, {
    operation: "listMyInvoices",
    method: "GET",
    path: `/api/v1/invoices${queryOf({ status: statuses.length > 0 ? statuses : null, limit: String(PAGE_SIZE), cursor: options.cursor ?? null })}`,
    market: caller.market,
    accessToken: caller.accessToken,
  });
}

export function getMyInvoice(caller: CustomerCaller, invoiceId: string): Promise<ApiResult<CustomerInvoice>> {
  return callApi(caller.connection, { operation: "getMyInvoice", method: "GET", path: idPath("/api/v1/invoices", invoiceId), market: caller.market, accessToken: caller.accessToken });
}

export function listMyReceipts(caller: CustomerCaller, cursor: string | null): Promise<ApiResult<CustomerReceiptPage>> {
  return callApi(caller.connection, {
    operation: "listMyReceipts",
    method: "GET",
    path: `/api/v1/receipts${queryOf({ limit: String(PAGE_SIZE), cursor })}`,
    market: caller.market,
    accessToken: caller.accessToken,
  });
}

export function getMyReceipt(caller: CustomerCaller, receiptId: string): Promise<ApiResult<CustomerReceipt>> {
  return callApi(caller.connection, { operation: "getMyReceipt", method: "GET", path: idPath("/api/v1/receipts", receiptId), market: caller.market, accessToken: caller.accessToken });
}

/** Public: the methods a market offers, for pages before checkout ("you can pay with …"). */
export function listMarketPaymentMethods(connection: ApiConnection, market: string): Promise<ApiResult<Schema<"PaymentMethodList">>> {
  if (!/^[A-Z]{2}$/.test(market)) throw new Error("Not a market code");
  return callApi(connection, { operation: "listMarketPaymentMethods", method: "GET", path: `/api/v1/markets/${market}/payment-methods`, market: null });
}

async function cachedPaymentMethods(baseUrl: string, market: string): Promise<PaymentMethod[]> {
  "use cache";
  cacheLife("hours");
  const result = await listMarketPaymentMethods({ baseUrl }, market);
  if (!result.ok) throw new Error("listMarketPaymentMethods failed");
  return result.data.items;
}

/**
 * The market's payment methods, cached on the server like other reference data (lib/market/
 * server.ts: keyed by the API address and market, no personal data; a failure is never cached),
 * for the names of methods on attempts and receipts. Null when they could not be read.
 */
export async function paymentMethodsOf(market: string): Promise<PaymentMethod[] | null> {
  const baseUrl = apiBaseUrl();
  if (baseUrl === null) return null;
  try {
    return await cachedPaymentMethods(baseUrl, market);
  } catch {
    return null;
  }
}

export async function getMyInvoiceCheckout(caller: CustomerCaller, invoiceId: string): Promise<ApiResult<Checkout>> {
  return callApi(caller.connection, {
    operation: "getMyInvoiceCheckout",
    method: "GET",
    path: idPath("/api/v1/invoices", invoiceId, "/checkout"),
    market: caller.market,
    accessToken: caller.accessToken,
    websiteServer: await websiteServerCredential(),
  });
}

/**
 * Starts an attempt. The Idempotency-Key belongs to the customer: the same key and body answer
 * with the original attempt, never a second one (billing.yaml "RETRY"), so a retry after a lost
 * answer or a 503 sends exactly the same request again.
 */
export async function startMyPaymentAttempt(caller: CustomerCaller, invoiceId: string, input: CustomerPaymentAttemptInput, idempotencyKey: string): Promise<ApiResult<PaymentAttemptProgress>> {
  return callApi(caller.connection, {
    operation: "startMyPaymentAttempt",
    method: "POST",
    path: idPath("/api/v1/invoices", invoiceId, "/payment-attempts"),
    market: caller.market,
    accessToken: caller.accessToken,
    body: input,
    idempotencyKey,
    websiteServer: await websiteServerCredential(),
  });
}

export async function getMyPaymentAttempt(caller: CustomerCaller, attemptId: string): Promise<ApiResult<PaymentAttemptProgress>> {
  return callApi(caller.connection, {
    operation: "getMyPaymentAttempt",
    method: "GET",
    path: idPath("/api/v1/payment-attempts", attemptId),
    market: caller.market,
    accessToken: caller.accessToken,
    websiteServer: await websiteServerCredential(),
  });
}

/** The customer came back from the gateway's page: only asks for a verify call; idempotent. */
export async function recordMyPaymentAttemptReturn(caller: CustomerCaller, attemptId: string): Promise<ApiResult<PaymentAttemptProgress>> {
  return callApi(caller.connection, {
    operation: "recordMyPaymentAttemptReturn",
    method: "POST",
    path: idPath("/api/v1/payment-attempts", attemptId, "/return"),
    market: caller.market,
    accessToken: caller.accessToken,
    websiteServer: await websiteServerCredential(),
  });
}
