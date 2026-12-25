import type { AgreementKind, BookingApi, InputError, OfferDraftInput, PriceCondition, ProviderArrangementKind } from "./api";
import { CODE, UUID } from "./api";
import { failedOutcome, invalidFormOutcome, type ActionOutcome, type RequestAction } from "./outcome";
import { scheduleFrom } from "./schedule";

/*
 * The screens' state changes, from a submitted form to the API call (booking.yaml staff
 * operations). The server actions (app/(console)/requests/actions.ts) check the session, the
 * permissions and the market, then run these. Every change sends the lockVersion the page was
 * rendered with, and every offer action names the version it is for (`offerVersion`): no action
 * acts on "the latest" version implicitly. Free texts are trimmed and refused when empty where the
 * contract has `minLength: 1`. No price is ever sent: the backend calculates it.
 */

type Fields = Pick<FormData, "get" | "getAll">;

const LOCK = /^[0-9]{1,15}$/;
const VERSION = /^[1-9][0-9]{0,8}$/;

export const AGREEMENT_KINDS: readonly AgreementKind[] = ["ONE_TIME_ORDER", "RECURRING_PLAN", "PLACEMENT"];
export const PRICE_CONDITIONS: readonly PriceCondition[] = ["URGENT", "SAME_DAY", "PUBLIC_HOLIDAY", "OUT_OF_HOURS"];
export const ARRANGEMENT_KINDS: readonly ProviderArrangementKind[] = ["TO_BE_ASSIGNED", "PROVISIONALLY_ALLOCATED"];

/** Text limits from the contract's schemas. */
export const LIMITS = { reason: 500, clarification: 1000, messageToCustomer: 1000, withdrawalMessage: 500 } as const;

function text(fields: Fields, name: string): string {
  const value = fields.get(name);
  return typeof value === "string" ? value.trim() : "";
}

function id(fields: Fields, name: string): string | null {
  const value = text(fields, name);
  return UUID.test(value) ? value : null;
}

function lockVersion(fields: Fields): number | null {
  const value = text(fields, "lockVersion");
  return LOCK.test(value) ? Number.parseInt(value, 10) : null;
}

function offerVersion(fields: Fields, name = "offerVersion"): number | null {
  const value = text(fields, name);
  return VERSION.test(value) ? Number.parseInt(value, 10) : null;
}

/** A required free text (a reason, a question): an error when empty or too long. */
function requiredText(fields: Fields, name: string, max: number, pointer: string, errors: InputError[]): string {
  const value = text(fields, name);
  if (value.length === 0) errors.push({ pointer, code: "required" });
  else if (value.length > max) errors.push({ pointer, code: "too_long" });
  return value;
}

/** An optional free text: undefined when empty, an error when too long. */
function optionalText(fields: Fields, name: string, max: number, pointer: string, errors: InputError[]): string | undefined {
  const value = text(fields, name);
  if (value.length > max) errors.push({ pointer, code: "too_long" });
  return value.length === 0 ? undefined : value;
}

const done = (action: RequestAction): { outcome: ActionOutcome } => ({ outcome: { status: "done", action } });

/** Every action stays on the request's page, which is rendered again with the new state. */
export interface CommandResult {
  readonly outcome: ActionOutcome;
}

/** SUBMITTED or CLARIFICATION_REQUIRED to UNDER_REVIEW (startRequestReview). */
export async function startReview(api: BookingApi, fields: Fields): Promise<CommandResult> {
  const requestId = id(fields, "requestId");
  const lock = lockVersion(fields);
  if (requestId === null || lock === null) return { outcome: invalidFormOutcome() };
  const result = await api.startReview(requestId, { lockVersion: lock });
  return result.ok ? done("startReview") : { outcome: failedOutcome(result) };
}

/** UNDER_REVIEW to CLARIFICATION_REQUIRED, with the question the customer sees (requestClarification). */
export async function requestClarification(api: BookingApi, fields: Fields): Promise<CommandResult> {
  const requestId = id(fields, "requestId");
  const lock = lockVersion(fields);
  if (requestId === null || lock === null) return { outcome: invalidFormOutcome() };
  const errors: InputError[] = [];
  const message = requiredText(fields, "message", LIMITS.clarification, "/message", errors);
  if (errors.length > 0) return { outcome: invalidFormOutcome(errors) };
  const result = await api.requestClarification(requestId, { lockVersion: lock, message });
  return result.ok ? done("requestClarification") : { outcome: failedOutcome(result) };
}

/** To DECLINED, with the internal reason the contract requires (declineRequest). */
export async function declineRequest(api: BookingApi, fields: Fields): Promise<CommandResult> {
  const requestId = id(fields, "requestId");
  const lock = lockVersion(fields);
  if (requestId === null || lock === null) return { outcome: invalidFormOutcome() };
  const errors: InputError[] = [];
  const reason = requiredText(fields, "reason", LIMITS.reason, "/reason", errors);
  if (errors.length > 0) return { outcome: invalidFormOutcome(errors) };
  const result = await api.declineRequest(requestId, { lockVersion: lock, reason });
  return result.ok ? done("decline") : { outcome: failedOutcome(result) };
}

/**
 * The operator's choices of the offer builder (OfferDraftInput without the answers): variant,
 * agreement kind, schedule, conditions, provider arrangement and a note to the customer. The price,
 * scope and policies are not inputs: the backend works them out and the response is the preview.
 */
export function draftChoices(fields: Fields, errors: InputError[]): Omit<OfferDraftInput, "answerChanges"> | null {
  const variantCode = text(fields, "variantCode");
  if (!CODE.test(variantCode)) errors.push({ pointer: "/variantCode", code: variantCode === "" ? "required" : "invalid" });
  const agreementKind = text(fields, "agreementKind") as AgreementKind;
  if (!AGREEMENT_KINDS.includes(agreementKind)) errors.push({ pointer: "/agreementKind", code: "required" });
  const schedule = scheduleFrom(fields, errors);
  const chosen = fields.getAll("conditions").filter((value): value is string => typeof value === "string");
  const conditions = PRICE_CONDITIONS.filter((condition) => chosen.includes(condition));
  if (conditions.length !== chosen.length) errors.push({ pointer: "/conditions", code: "invalid" });
  const kind = text(fields, "providerArrangement") as ProviderArrangementKind;
  const providerId = text(fields, "providerId");
  if (!ARRANGEMENT_KINDS.includes(kind)) errors.push({ pointer: "/providerArrangement/kind", code: "required" });
  if (kind === "PROVISIONALLY_ALLOCATED" && !UUID.test(providerId)) {
    errors.push({ pointer: "/providerArrangement/providerId", code: providerId === "" ? "required" : "invalid" });
  }
  const messageToCustomer = optionalText(fields, "messageToCustomer", LIMITS.messageToCustomer, "/messageToCustomer", errors);
  if (errors.length > 0 || schedule === null) return null;
  const providerArrangement = kind === "PROVISIONALLY_ALLOCATED" ? { kind, providerId } : { kind };
  const choices: Omit<OfferDraftInput, "answerChanges"> = { variantCode, agreementKind, schedule, conditions, providerArrangement };
  return messageToCustomer === undefined ? choices : { ...choices, messageToCustomer };
}

/** Starts the request's offer with version 1 as a draft, priced by the backend (createOffer). */
export async function createOffer(api: BookingApi, fields: Fields): Promise<CommandResult> {
  const requestId = id(fields, "requestId");
  if (requestId === null) return { outcome: invalidFormOutcome() };
  const errors: InputError[] = [];
  const choices = draftChoices(fields, errors);
  if (choices === null) return { outcome: invalidFormOutcome(errors) };
  const result = await api.createOffer(requestId, choices);
  return result.ok ? done("createOffer") : { outcome: failedOutcome(result) };
}

/** Replaces the open draft's choices and prices it again (updateOfferDraft); the answers are kept. */
export async function updateOfferDraft(api: BookingApi, fields: Fields): Promise<CommandResult> {
  const offerId = id(fields, "offerId");
  const lock = lockVersion(fields);
  const version = offerVersion(fields);
  if (offerId === null || lock === null || version === null) return { outcome: invalidFormOutcome() };
  const errors: InputError[] = [];
  const choices = draftChoices(fields, errors);
  if (choices === null) return { outcome: invalidFormOutcome(errors) };
  const result = await api.updateOfferDraft(offerId, { lockVersion: lock, offerVersion: version, ...choices });
  return result.ok ? done("updateDraft") : { outcome: failedOutcome(result) };
}

/** Adds a new draft version copied from a sent one (reviseOffer); without `fromVersion` the API picks it. */
export async function reviseOffer(api: BookingApi, fields: Fields): Promise<CommandResult> {
  const offerId = id(fields, "offerId");
  const lock = lockVersion(fields);
  if (offerId === null || lock === null) return { outcome: invalidFormOutcome() };
  const from = text(fields, "fromVersion");
  const fromVersion = from === "" ? undefined : offerVersion(fields, "fromVersion");
  if (fromVersion === null) return { outcome: invalidFormOutcome() };
  const result = await api.reviseOffer(offerId, fromVersion === undefined ? { lockVersion: lock } : { lockVersion: lock, fromVersion });
  return result.ok ? done("revise") : { outcome: failedOutcome(result) };
}

/**
 * Sends the open draft version to the customer (sendOffer). A 409 `booking-state-conflict` here
 * includes "the policies in force changed since the draft was priced", hence its own message.
 */
export async function sendOffer(api: BookingApi, fields: Fields): Promise<CommandResult> {
  const offerId = id(fields, "offerId");
  const lock = lockVersion(fields);
  const version = offerVersion(fields);
  if (offerId === null || lock === null || version === null) return { outcome: invalidFormOutcome() };
  const result = await api.sendOffer(offerId, { lockVersion: lock, offerVersion: version });
  return result.ok ? done("send") : { outcome: failedOutcome(result, "send") };
}

/**
 * Withdraws the SENT version or discards the open draft (withdrawOffer). The reason is internal
 * and required; the message to the customer only goes with a SENT version.
 */
export async function withdrawOffer(api: BookingApi, fields: Fields): Promise<CommandResult> {
  const offerId = id(fields, "offerId");
  const lock = lockVersion(fields);
  const version = offerVersion(fields);
  const which = text(fields, "which");
  if (offerId === null || lock === null || version === null || (which !== "sent" && which !== "draft")) return { outcome: invalidFormOutcome() };
  const errors: InputError[] = [];
  const reason = requiredText(fields, "reason", LIMITS.reason, "/reason", errors);
  const message = which === "sent" ? optionalText(fields, "messageToCustomer", LIMITS.withdrawalMessage, "/messageToCustomer", errors) : undefined;
  if (errors.length > 0) return { outcome: invalidFormOutcome(errors) };
  const input = message === undefined ? { lockVersion: lock, offerVersion: version, reason } : { lockVersion: lock, offerVersion: version, reason, messageToCustomer: message };
  const result = await api.withdrawOffer(offerId, input);
  return result.ok ? done(which === "sent" ? "withdrawSent" : "discardDraft") : { outcome: failedOutcome(result) };
}
