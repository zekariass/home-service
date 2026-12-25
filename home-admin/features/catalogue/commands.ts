import type { CatalogueApi, InputError, PriceBookContent, FormDefinition } from "./api";
import { IDEMPOTENCY_KEY } from "./api";
import { failedOutcome, invalidFormOutcome, type ActionOutcome } from "./outcome";
import { localTimeToUtc } from "./time";

/*
 * The screen's mutations, from a submitted form to the API call (pricing.yaml, catalogue.yaml).
 * The server actions (app/(console)/catalogue/actions.ts) check the session and the permissions,
 * then run these. Every mutation sends the lockVersion the form was rendered with; those the
 * contract gives an Idempotency-Key send the key of the user's action, which the form keeps for a
 * retry (outcome.ts `planAttempt`). Free texts are trimmed and left out when empty, as the
 * contract's `minLength: 1` asks.
 */

export interface CommandResult {
  readonly outcome: ActionOutcome;
  /** The price book version the staff member made (created, edited or submitted), to remember. */
  readonly madeVersionId?: string;
  /** Where to go next, for a new draft. */
  readonly redirectTo?: string;
}

type Fields = Pick<FormData, "get">;

const MAX_TEXT = 500;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const FINGERPRINT = /^[0-9a-f]{64}$/;
const CODE = /^[a-z][a-z0-9]*(-[a-z0-9]+)*$/;

function text(fields: Fields, name: string): string {
  const value = fields.get(name);
  return typeof value === "string" ? value.trim() : "";
}

interface Common {
  readonly serviceCode: string;
  readonly versionId: string;
  readonly lockVersion: number;
  readonly key: string;
}

/** Reads what every version mutation needs; null when the form was tampered with. */
function common(fields: Fields, { needsVersion = true, needsLock = true } = {}): Common | null {
  const serviceCode = text(fields, "serviceCode");
  const versionId = text(fields, "versionId");
  const lock = text(fields, "lockVersion");
  const key = text(fields, "idempotencyKey");
  if (!CODE.test(serviceCode)) return null;
  if (needsVersion && !UUID.test(versionId)) return null;
  if (needsLock && !/^[0-9]{1,15}$/.test(lock)) return null;
  if (!IDEMPOTENCY_KEY.test(key)) return null;
  return { serviceCode, versionId, lockVersion: needsLock ? Number.parseInt(lock, 10) : 0, key };
}

/** An optional free text (a reason, a note, a change summary), or an error when too long. */
function optionalText(fields: Fields, name: string, errors: InputError[], pointer: string): string | undefined {
  const value = text(fields, name);
  if (value.length > MAX_TEXT) errors.push({ pointer, code: "too_long" });
  return value.length === 0 ? undefined : value;
}

/** The effective time typed in the market's time zone, as UTC; undefined when left empty. */
function effectiveFrom(fields: Fields, timeZone: string, errors: InputError[]): string | undefined {
  const local = text(fields, "effectiveFrom");
  if (local.length === 0) return undefined;
  const result = localTimeToUtc(local, timeZone);
  if (result.ok) return result.instant;
  errors.push({ pointer: "/effectiveFrom", code: `${result.problem}_time` });
  return undefined;
}

function json<T>(fields: Fields, name: string, errors: InputError[], pointer: string): T | null {
  try {
    const value = JSON.parse(text(fields, name)) as unknown;
    if (typeof value === "object" && value !== null && !Array.isArray(value)) return value as T;
  } catch {
    // Reported below.
  }
  errors.push({ pointer, code: "invalid_json" });
  return null;
}

const withOptional = <T extends object>(value: T, extra: Record<string, string | undefined>): T => {
  const result: Record<string, unknown> = { ...(value as Record<string, unknown>) };
  for (const [name, item] of Object.entries(extra)) if (item !== undefined) result[name] = item;
  return result as unknown as T;
};

const versionPage = (serviceCode: string, versionId: string) => `/catalogue/${serviceCode}/price-book/${versionId}`;

/** Saves a price book draft: a new one (createAdminPriceBookDraft) or an edit (updateAdminPriceBookDraft). */
export async function savePriceBookDraft(api: CatalogueApi, fields: Fields): Promise<CommandResult> {
  const isNew = text(fields, "versionId").length === 0;
  const base = common(fields, { needsVersion: !isNew, needsLock: !isNew });
  if (base === null) return { outcome: invalidFormOutcome(null) };
  const errors: InputError[] = [];
  const content = json<PriceBookContent>(fields, "content", errors, "/content");
  const changeSummary = optionalText(fields, "changeSummary", errors, "/changeSummary");
  if (content === null || errors.length > 0) return { outcome: invalidFormOutcome(base.key, errors) };
  if (isNew) {
    const result = await api.createPriceBookDraft(base.serviceCode, withOptional({ content }, { changeSummary }), base.key);
    if (!result.ok) return { outcome: failedOutcome(result, base.key) };
    return {
      outcome: { status: "done", attempt: base.key, versionId: result.data.versionId },
      madeVersionId: result.data.versionId,
      redirectTo: versionPage(base.serviceCode, result.data.versionId),
    };
  }
  // The update has no Idempotency-Key in the contract: the lockVersion makes a repeat a 409.
  const result = await api.updatePriceBookDraft(base.serviceCode, base.versionId, withOptional({ lockVersion: base.lockVersion, content }, { changeSummary }));
  if (!result.ok) return { outcome: failedOutcome(result, base.key) };
  return { outcome: { status: "done", attempt: base.key, versionId: base.versionId }, madeVersionId: base.versionId };
}

/** Sends a draft for approval (submitAdminPriceBookVersion), with the effective time read in the market's zone. */
export async function submitPriceBookVersion(api: CatalogueApi, fields: Fields, timeZone: string): Promise<CommandResult> {
  const base = common(fields);
  if (base === null) return { outcome: invalidFormOutcome(null) };
  const errors: InputError[] = [];
  const when = effectiveFrom(fields, timeZone, errors);
  const note = optionalText(fields, "note", errors, "/note");
  if (errors.length > 0) return { outcome: invalidFormOutcome(base.key, errors) };
  const result = await api.submitPriceBookVersion(base.serviceCode, base.versionId, withOptional({ lockVersion: base.lockVersion }, { effectiveFrom: when, note }), base.key);
  if (!result.ok) return { outcome: failedOutcome(result, base.key) };
  return { outcome: { status: "done", attempt: base.key }, madeVersionId: base.versionId };
}

export async function withdrawPriceBookVersion(api: CatalogueApi, fields: Fields): Promise<CommandResult> {
  const base = common(fields);
  if (base === null) return { outcome: invalidFormOutcome(null) };
  const errors: InputError[] = [];
  const reason = optionalText(fields, "reason", errors, "/reason");
  if (errors.length > 0) return { outcome: invalidFormOutcome(base.key, errors) };
  const result = await api.withdrawPriceBookVersion(base.serviceCode, base.versionId, withOptional({ lockVersion: base.lockVersion }, { reason }), base.key);
  return { outcome: result.ok ? { status: "done", attempt: base.key } : failedOutcome(result, base.key) };
}

export async function discardPriceBookDraft(api: CatalogueApi, fields: Fields): Promise<CommandResult> {
  const base = common(fields);
  if (base === null) return { outcome: invalidFormOutcome(null) };
  const errors: InputError[] = [];
  const reason = optionalText(fields, "reason", errors, "/reason");
  if (errors.length > 0) return { outcome: invalidFormOutcome(base.key, errors) };
  const result = await api.discardPriceBookDraft(base.serviceCode, base.versionId, withOptional({ lockVersion: base.lockVersion }, { reason }), base.key);
  return { outcome: result.ok ? { status: "done", attempt: base.key } : failedOutcome(result, base.key) };
}

/** Cancels a scheduled version (cancelAdminPriceBookVersion); the contract requires a reason. */
export async function cancelPriceBookVersion(api: CatalogueApi, fields: Fields): Promise<CommandResult> {
  const base = common(fields);
  if (base === null) return { outcome: invalidFormOutcome(null) };
  const errors: InputError[] = [];
  const reason = optionalText(fields, "reason", errors, "/reason");
  if (reason === undefined) errors.push({ pointer: "/reason", code: "required" });
  if (errors.length > 0 || reason === undefined) return { outcome: invalidFormOutcome(base.key, errors) };
  const result = await api.cancelPriceBookVersion(base.serviceCode, base.versionId, { lockVersion: base.lockVersion, reason }, base.key);
  return { outcome: result.ok ? { status: "done", attempt: base.key } : failedOutcome(result, base.key) };
}

/**
 * The checker's decision (decideAdminPriceBookVersion): the submission they reviewed and, to
 * approve, the fingerprint of the test run the page showed them; a rejection needs a reason.
 */
export async function decidePriceBookVersion(api: CatalogueApi, fields: Fields): Promise<CommandResult> {
  const base = common(fields, { needsLock: false });
  if (base === null) return { outcome: invalidFormOutcome(null) };
  const decision = text(fields, "decision");
  const reviewedSubmission = text(fields, "reviewedSubmission");
  const reviewedTestRun = text(fields, "reviewedTestRun");
  const errors: InputError[] = [];
  const reason = optionalText(fields, "reason", errors, "/reason");
  if ((decision !== "APPROVE" && decision !== "REJECT") || !UUID.test(reviewedSubmission)) return { outcome: invalidFormOutcome(null) };
  if (decision === "APPROVE" && !FINGERPRINT.test(reviewedTestRun)) return { outcome: invalidFormOutcome(null) };
  if (decision === "REJECT" && reason === undefined) errors.push({ pointer: "/reason", code: "required" });
  if (errors.length > 0) return { outcome: invalidFormOutcome(base.key, errors) };
  const input =
    decision === "APPROVE"
      ? withOptional({ decision: "APPROVE" as const, reviewedSubmission, reviewedTestRun }, { reason })
      : { decision: "REJECT" as const, reviewedSubmission, reason: reason as string };
  const result = await api.decidePriceBookVersion(base.serviceCode, base.versionId, input, base.key);
  return { outcome: result.ok ? { status: "done", attempt: base.key } : failedOutcome(result, base.key) };
}

/** Saves a form draft: a new one (createAdminServiceFormDraft) or an edit (updateAdminServiceFormDraft). */
export async function saveFormDraft(api: CatalogueApi, fields: Fields): Promise<CommandResult> {
  const isNew = text(fields, "versionId").length === 0;
  const base = common(fields, { needsVersion: !isNew, needsLock: !isNew });
  if (base === null) return { outcome: invalidFormOutcome(null) };
  const errors: InputError[] = [];
  const definition = json<FormDefinition>(fields, "definition", errors, "/definition");
  const changeSummary = optionalText(fields, "changeSummary", errors, "/changeSummary");
  if (definition === null || errors.length > 0) return { outcome: invalidFormOutcome(base.key, errors) };
  if (isNew) {
    const result = await api.createFormDraft(base.serviceCode, withOptional({ definition }, { changeSummary }), base.key);
    if (!result.ok) return { outcome: failedOutcome(result, base.key) };
    return {
      outcome: { status: "done", attempt: base.key, versionId: result.data.versionId },
      redirectTo: `/catalogue/${base.serviceCode}/form/${result.data.versionId}`,
    };
  }
  const result = await api.updateFormDraft(base.serviceCode, base.versionId, withOptional({ lockVersion: base.lockVersion, definition }, { changeSummary }));
  return { outcome: result.ok ? { status: "done", attempt: base.key } : failedOutcome(result, base.key) };
}

export async function publishFormVersion(api: CatalogueApi, fields: Fields, timeZone: string): Promise<CommandResult> {
  const base = common(fields);
  if (base === null) return { outcome: invalidFormOutcome(null) };
  const errors: InputError[] = [];
  const when = effectiveFrom(fields, timeZone, errors);
  const reason = optionalText(fields, "reason", errors, "/reason");
  if (errors.length > 0) return { outcome: invalidFormOutcome(base.key, errors) };
  const result = await api.publishFormVersion(base.serviceCode, base.versionId, withOptional({ lockVersion: base.lockVersion }, { effectiveFrom: when, reason }), base.key);
  return { outcome: result.ok ? { status: "done", attempt: base.key } : failedOutcome(result, base.key) };
}

export async function discardFormDraft(api: CatalogueApi, fields: Fields): Promise<CommandResult> {
  const base = common(fields);
  if (base === null) return { outcome: invalidFormOutcome(null) };
  const errors: InputError[] = [];
  const reason = optionalText(fields, "reason", errors, "/reason");
  if (errors.length > 0) return { outcome: invalidFormOutcome(base.key, errors) };
  const result = await api.discardFormDraft(base.serviceCode, base.versionId, withOptional({ lockVersion: base.lockVersion }, { reason }), base.key);
  return { outcome: result.ok ? { status: "done", attempt: base.key } : failedOutcome(result, base.key) };
}
