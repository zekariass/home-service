import type { Schema } from "@home-service/api-client";

import { FINGERPRINT, IDEMPOTENCY_KEY, MARKET_CODE, SECTION_CODE, UUID, type InputError, type MarketSetupApi, type MarketText, type SettingsContent, type ZoneBoundary } from "./api";
import { CALENDARS, CLOCKS, CURRENCY_DISPLAYS, isOneOf, ROUNDING_MODES, TIME_CONVENTIONS } from "./enums";
import { failedOutcome, invalidFormOutcome, type ActionOutcome } from "./outcome";
import { localTimeToUtc } from "./time";

/*
 * The screens' mutations, from a submitted form to the API call (markets.yaml, MARKET SET-UP IN
 * ADMIN). The server actions (app/(console)/market-setup/actions.ts) check the session and the
 * permissions, then run these. Every change to an existing record sends the lockVersion the form
 * was rendered with; operations the contract gives an Idempotency-Key send the key of the user's
 * action, which the form keeps for a retry (outcome.ts `planAttempt`). Free texts are trimmed and
 * left out when empty, as the contract's `minLength: 1` asks. Nothing here decides a business rule:
 * the backend validates every value (422 with pointers) and the screens show its answer.
 */

export interface CommandResult {
  readonly outcome: ActionOutcome;
  /** The settings version the staff member made (created, edited or submitted), to remember. */
  readonly madeVersionId?: string;
  /** Where to go next, for a new record. */
  readonly redirectTo?: string;
}

type Fields = Pick<FormData, "get" | "getAll">;

const ITEM_CODE = /^[A-Z][A-Z_]{1,60}$/;
const LOCK = /^[0-9]{1,15}$/;
const LANGUAGE = /^[a-z]{2,3}(-[A-Za-z0-9]{2,8})*$/;

function text(fields: Fields, name: string): string {
  const value = fields.get(name);
  return typeof value === "string" ? value.trim() : "";
}

function checked(fields: Fields, name: string): boolean {
  return fields.get(name) === "on" || fields.get(name) === "true";
}

/** The key of the user's action and the market the form names; null when the form was tampered with. */
function base(fields: Fields): { readonly code: string; readonly key: string } | null {
  const code = text(fields, "market");
  const key = text(fields, "idempotencyKey");
  return MARKET_CODE.test(code) && IDEMPOTENCY_KEY.test(key) ? { code, key } : null;
}

function lockVersion(fields: Fields): number | null {
  const value = text(fields, "lockVersion");
  return LOCK.test(value) ? Number.parseInt(value, 10) : null;
}

/** An optional free text (a reason, a note, a change summary), or an error when too long. */
function optionalText(fields: Fields, name: string, errors: InputError[], max = 500): string | undefined {
  const value = text(fields, name);
  if (value.length > max) errors.push({ pointer: `/${name}`, code: "too_long" });
  return value.length === 0 ? undefined : value;
}

function requiredText(fields: Fields, name: string, errors: InputError[], max = 500): string | undefined {
  const value = optionalText(fields, name, errors, max);
  if (value === undefined) errors.push({ pointer: `/${name}`, code: "required" });
  return value;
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

const withOptional = <T extends object>(value: T, extra: Record<string, unknown>): T => {
  const result: Record<string, unknown> = { ...(value as Record<string, unknown>) };
  for (const [name, item] of Object.entries(extra)) if (item !== undefined) result[name] = item;
  return result as unknown as T;
};

function done(key: string, extra: Omit<CommandResult, "outcome"> = {}): CommandResult {
  return { outcome: { status: "done", attempt: key }, ...extra };
}

/**
 * The texts of a name in each of the market's languages, from the fields `names.<language>` and
 * `review.<language>` (needs a native speaker's review). A language left empty is a missing
 * translation, which the Market Pack shows; it is not refused here (markets.yaml AdminMarketTexts).
 */
export function textsFrom(fields: Fields, languages: readonly string[], errors: InputError[]): MarketText[] {
  return languages.flatMap((language, index) => {
    if (!LANGUAGE.test(language)) return [];
    const value = text(fields, `names.${language}`);
    if (value.length === 0) return [];
    if (value.length > 200) errors.push({ pointer: `/names/${index}/text`, code: "too_long" });
    return [{ language, text: value, needsReview: checked(fields, `review.${language}`) }];
  });
}

function languagesOf(fields: Fields): string[] {
  return fields
    .getAll("languages")
    .flatMap((value) => (typeof value === "string" && LANGUAGE.test(value.trim()) ? [value.trim()] : []));
}

/** Every `secretName` in a content document, with its JSON pointer. */
export function secretNames(content: unknown, pointer = ""): { readonly pointer: string; readonly name: string }[] {
  if (Array.isArray(content)) return content.flatMap((item, index) => secretNames(item, `${pointer}/${index}`));
  if (typeof content !== "object" || content === null) return [];
  return Object.entries(content as Record<string, unknown>).flatMap(([name, value]) =>
    name === "secretName" && typeof value === "string"
      ? [{ pointer: `${pointer}/secretName`, name: value }]
      : secretNames(value, `${pointer}/${name.replace(/~/g, "~0").replace(/\//g, "~1")}`),
  );
}

/**
 * The secret names of a content document that are outside the market's own namespace
 * `markets/<code in lower case>/` (markets.yaml SECRETS), or that climb out of it with an empty,
 * `.` or `..` segment. The backend refuses them with 422 `secret_outside_market`; the console
 * refuses them first, with the same code, so a name outside the market is never sent.
 */
export function secretsOutsideMarket(content: unknown, marketCode: string): InputError[] {
  const prefix = `markets/${marketCode.toLowerCase()}/`;
  return secretNames(content).flatMap(({ pointer, name }) => {
    const rest = name.startsWith(prefix) ? name.slice(prefix.length) : null;
    const climbs = rest === null || rest.length === 0 || rest.split("/").some((part) => part === "" || part === "." || part === "..");
    return climbs ? [{ pointer: `/content${pointer}`, code: "secret_outside_market" }] : [];
  });
}

function json(fields: Fields, name: string, errors: InputError[], pointer: string): Record<string, unknown> | null {
  try {
    const value = JSON.parse(text(fields, name)) as unknown;
    if (typeof value === "object" && value !== null && !Array.isArray(value)) return value as Record<string, unknown>;
  } catch {
    // Reported below.
  }
  errors.push({ pointer, code: "invalid_json" });
  return null;
}

// --- Markets -------------------------------------------------------------------------------------

/**
 * Creates a DRAFT market (createAdminMarket) with version 1 of its `general` section. Rounding and
 * the currency display have no default (Q5): the form requires a choice and the backend validates it.
 */
export async function createMarket(api: MarketSetupApi, fields: Fields): Promise<CommandResult> {
  const key = text(fields, "idempotencyKey");
  if (!IDEMPOTENCY_KEY.test(key)) return { outcome: invalidFormOutcome(null) };
  const errors: InputError[] = [];
  const code = text(fields, "code").toUpperCase();
  if (!MARKET_CODE.test(code)) errors.push({ pointer: "/code", code: "invalid" });
  const name = requiredText(fields, "name", errors, 100);
  const languages = languagesOf(fields);
  if (languages.length === 0) errors.push({ pointer: "/general/languages", code: "required" });
  const defaultLanguage = text(fields, "defaultLanguage");
  if (!LANGUAGE.test(defaultLanguage)) errors.push({ pointer: "/general/defaultLanguage", code: "required" });
  const defaultCurrency = text(fields, "defaultCurrency");
  if (!/^[A-Z]{3}$/.test(defaultCurrency)) errors.push({ pointer: "/general/defaultCurrency", code: "required" });
  const roundingMode = text(fields, "roundingMode");
  if (!isOneOf(ROUNDING_MODES, roundingMode)) errors.push({ pointer: "/general/customerRounding/mode", code: "required" });
  const increment = text(fields, "roundingIncrement");
  if (!/^[0-9]+(\.[0-9]+)?$/.test(increment)) errors.push({ pointer: "/general/customerRounding/increment", code: "invalid" });
  const currencyDisplay = text(fields, "currencyDisplay");
  if (!isOneOf(CURRENCY_DISPLAYS, currencyDisplay)) errors.push({ pointer: "/general/currencyDisplay", code: "required" });
  const timeZone = text(fields, "timeZone");
  if (timeZone.length === 0 || timeZone.length > 64) errors.push({ pointer: "/general/timeZone", code: "required" });
  const calendars = CALENDARS.filter((calendar) => fields.getAll("calendars").includes(calendar));
  if (calendars.length === 0) errors.push({ pointer: "/general/calendarDisplay/calendars", code: "required" });
  const conventions = TIME_CONVENTIONS.filter((convention) => fields.getAll("conventions").includes(convention));
  if (conventions.length === 0) errors.push({ pointer: "/general/timeOfDay/conventions", code: "required" });
  const clock = text(fields, "clock");
  if (!isOneOf(CLOCKS, clock)) errors.push({ pointer: "/general/timeOfDay/clock", code: "required" });
  const names = textsFrom(fields, languages, errors);
  if (errors.length > 0 || name === undefined || !isOneOf(ROUNDING_MODES, roundingMode) || !isOneOf(CURRENCY_DISPLAYS, currencyDisplay) || !isOneOf(CLOCKS, clock)) {
    return { outcome: invalidFormOutcome(key, errors) };
  }
  const input: Schema<"AdminMarketInput"> = {
    code,
    general: {
      section: "general",
      name,
      names,
      defaultCurrency,
      customerRounding: { mode: roundingMode, increment },
      currencyDisplay,
      languages,
      defaultLanguage,
      timeZone,
      calendarDisplay: { calendars, gregorianAlongside: checked(fields, "gregorianAlongside") },
      timeOfDay: { conventions, clock },
    },
  };
  const result = await api.createMarket(input, key);
  if (!result.ok) return { outcome: failedOutcome(result, key) };
  return done(key, { redirectTo: `/market-setup/${result.data.code}` });
}

// --- Settings versions ---------------------------------------------------------------------------

interface VersionForm {
  readonly code: string;
  readonly key: string;
  readonly section: string;
  readonly versionId: string;
  readonly lockVersion: number;
}

function versionForm(fields: Fields, { needsVersion = true } = {}): VersionForm | null {
  const common = base(fields);
  const section = text(fields, "section");
  const versionId = text(fields, "versionId");
  const lock = lockVersion(fields);
  if (common === null || !SECTION_CODE.test(section)) return null;
  if (needsVersion && (!UUID.test(versionId) || lock === null)) return null;
  return { ...common, section, versionId, lockVersion: lock ?? 0 };
}

const versionPage = (code: string, section: string, versionId: string) => `/market-setup/${code}/settings/${section}/${versionId}`;

/**
 * Saves a settings draft: a new version (createAdminMarketSettingsDraft) or an edit
 * (updateAdminMarketSettingsDraft), with the whole content as JSON. Its `section` must be the
 * page's; secret names must stay in the market's namespace (both refused here and by the backend).
 */
export async function saveSettingsDraft(api: MarketSetupApi, fields: Fields): Promise<CommandResult> {
  const isNew = text(fields, "versionId").length === 0;
  const form = versionForm(fields, { needsVersion: !isNew });
  if (form === null) return { outcome: invalidFormOutcome(null) };
  const errors: InputError[] = [];
  const content = json(fields, "content", errors, "/content");
  const changeSummary = optionalText(fields, "changeSummary", errors);
  if (content !== null) {
    if (content.section !== form.section) errors.push({ pointer: "/content/section", code: "section_mismatch" });
    errors.push(...secretsOutsideMarket(content, form.code));
  }
  if (content === null || errors.length > 0) return { outcome: invalidFormOutcome(form.key, errors) };
  const typed = content as unknown as SettingsContent;
  if (isNew) {
    const result = await api.createDraft(form.code, form.section, withOptional({ content: typed }, { changeSummary }), form.key);
    if (!result.ok) return { outcome: failedOutcome(result, form.key) };
    return done(form.key, { madeVersionId: result.data.versionId, redirectTo: versionPage(form.code, form.section, result.data.versionId) });
  }
  // The update has no Idempotency-Key in the contract: the lockVersion makes a repeat a 409.
  const result = await api.updateDraft(form.code, form.section, form.versionId, withOptional({ lockVersion: form.lockVersion, content: typed }, { changeSummary }));
  if (!result.ok) return { outcome: failedOutcome(result, form.key) };
  return done(form.key, { madeVersionId: form.versionId });
}

/** Publishes a draft (publishAdminMarketSettingsVersion), now or from a time typed in the market's zone. */
export async function publishSettingsVersion(api: MarketSetupApi, fields: Fields, timeZone: string): Promise<CommandResult> {
  const form = versionForm(fields);
  if (form === null) return { outcome: invalidFormOutcome(null) };
  const errors: InputError[] = [];
  const when = effectiveFrom(fields, timeZone, errors);
  if (errors.length > 0) return { outcome: invalidFormOutcome(form.key, errors) };
  const result = await api.publishVersion(form.code, form.section, form.versionId, withOptional({ lockVersion: form.lockVersion }, { effectiveFrom: when }), form.key);
  return result.ok ? done(form.key) : { outcome: failedOutcome(result, form.key) };
}

/** Sends a draft for a checker's approval (submitAdminMarketSettingsVersion), where the section requires it. */
export async function submitSettingsVersion(api: MarketSetupApi, fields: Fields, timeZone: string): Promise<CommandResult> {
  const form = versionForm(fields);
  if (form === null) return { outcome: invalidFormOutcome(null) };
  const errors: InputError[] = [];
  const when = effectiveFrom(fields, timeZone, errors);
  const note = optionalText(fields, "note", errors);
  if (errors.length > 0) return { outcome: invalidFormOutcome(form.key, errors) };
  const result = await api.submitVersion(form.code, form.section, form.versionId, withOptional({ lockVersion: form.lockVersion }, { effectiveFrom: when, note }), form.key);
  return result.ok ? done(form.key, { madeVersionId: form.versionId }) : { outcome: failedOutcome(result, form.key) };
}

/** The checker's decision (decideAdminMarketSettingsVersion); a rejection needs a reason. */
export async function decideSettingsVersion(api: MarketSetupApi, fields: Fields): Promise<CommandResult> {
  const form = versionForm(fields);
  if (form === null) return { outcome: invalidFormOutcome(null) };
  const decision = text(fields, "decision");
  if (decision !== "APPROVE" && decision !== "REJECT") return { outcome: invalidFormOutcome(null) };
  const errors: InputError[] = [];
  const reason = decision === "REJECT" ? requiredText(fields, "reason", errors) : optionalText(fields, "reason", errors);
  if (errors.length > 0) return { outcome: invalidFormOutcome(form.key, errors) };
  const result = await api.decideVersion(form.code, form.section, form.versionId, withOptional({ lockVersion: form.lockVersion, decision }, { reason }), form.key);
  return result.ok ? done(form.key) : { outcome: failedOutcome(result, form.key) };
}

export async function discardSettingsDraft(api: MarketSetupApi, fields: Fields): Promise<CommandResult> {
  const form = versionForm(fields);
  if (form === null) return { outcome: invalidFormOutcome(null) };
  const errors: InputError[] = [];
  const reason = optionalText(fields, "reason", errors);
  if (errors.length > 0) return { outcome: invalidFormOutcome(form.key, errors) };
  const result = await api.discardDraft(form.code, form.section, form.versionId, withOptional({ lockVersion: form.lockVersion }, { reason }), form.key);
  return result.ok ? done(form.key) : { outcome: failedOutcome(result, form.key) };
}

/** Cancels a scheduled version before it takes effect (cancelAdminMarketSettingsVersion); a reason is required. */
export async function cancelSettingsVersion(api: MarketSetupApi, fields: Fields): Promise<CommandResult> {
  const form = versionForm(fields);
  if (form === null) return { outcome: invalidFormOutcome(null) };
  const errors: InputError[] = [];
  const reason = requiredText(fields, "reason", errors);
  if (errors.length > 0 || reason === undefined) return { outcome: invalidFormOutcome(form.key, errors) };
  const result = await api.cancelVersion(form.code, form.section, form.versionId, { lockVersion: form.lockVersion, reason }, form.key);
  return result.ok ? done(form.key) : { outcome: failedOutcome(result, form.key) };
}

// --- Cities, sub-cities and coverage zones -------------------------------------------------------

function marketLanguages(fields: Fields): string[] {
  return text(fields, "marketLanguages")
    .split(",")
    .map((language) => language.trim())
    .filter((language) => LANGUAGE.test(language));
}

/** Adds a city (createAdminCity) or changes one (updateAdminCity, with its lockVersion). */
export async function saveCity(api: MarketSetupApi, fields: Fields): Promise<CommandResult> {
  const common = base(fields);
  if (common === null) return { outcome: invalidFormOutcome(null) };
  const cityId = text(fields, "cityId");
  const errors: InputError[] = [];
  const name = requiredText(fields, "name", errors, 100);
  const timeZone = requiredText(fields, "timeZone", errors, 64);
  const names = textsFrom(fields, marketLanguages(fields), errors);
  const active = checked(fields, "active");
  if (errors.length > 0 || name === undefined || timeZone === undefined) return { outcome: invalidFormOutcome(common.key, errors) };
  if (cityId.length === 0) {
    const result = await api.createCity(common.code, { name, names, timeZone, active }, common.key);
    return result.ok ? done(common.key) : { outcome: failedOutcome(result, common.key) };
  }
  const lock = lockVersion(fields);
  if (!UUID.test(cityId) || lock === null) return { outcome: invalidFormOutcome(null) };
  const result = await api.updateCity(common.code, cityId, { lockVersion: lock, name, names, timeZone, active });
  return result.ok ? done(common.key) : { outcome: failedOutcome(result, common.key) };
}

/** Adds a sub-city to a city (createAdminSubCity) or changes one (updateAdminSubCity). */
export async function saveSubCity(api: MarketSetupApi, fields: Fields): Promise<CommandResult> {
  const common = base(fields);
  const cityId = text(fields, "cityId");
  if (common === null || !UUID.test(cityId)) return { outcome: invalidFormOutcome(null) };
  const subCityId = text(fields, "subCityId");
  const errors: InputError[] = [];
  const name = requiredText(fields, "name", errors, 100);
  const names = textsFrom(fields, marketLanguages(fields), errors);
  const active = checked(fields, "active");
  if (errors.length > 0 || name === undefined) return { outcome: invalidFormOutcome(common.key, errors) };
  if (subCityId.length === 0) {
    const result = await api.createSubCity(common.code, cityId, { name, names, active }, common.key);
    return result.ok ? done(common.key) : { outcome: failedOutcome(result, common.key) };
  }
  const lock = lockVersion(fields);
  if (!UUID.test(subCityId) || lock === null) return { outcome: invalidFormOutcome(null) };
  const result = await api.updateSubCity(common.code, cityId, subCityId, { lockVersion: lock, name, names, active });
  return result.ok ? done(common.key) : { outcome: failedOutcome(result, common.key) };
}

/**
 * The boundary drawn on the map or pasted, as a GeoJSON Polygon or MultiPolygon (RFC 7946). Only
 * its shape is checked here (the type, arrays of numeric positions); whether it is a valid
 * geometry, closed, not self-intersecting and within one side of the antimeridian is the backend's
 * (422 `invalid_geometry`, `crosses_antimeridian`), which the screen shows with the pointer.
 */
export function boundaryFrom(value: unknown): ZoneBoundary | null {
  if (typeof value !== "object" || value === null) return null;
  const { type, coordinates } = value as { type?: unknown; coordinates?: unknown };
  const position = (item: unknown) => Array.isArray(item) && item.length === 2 && item.every((number) => typeof number === "number" && Number.isFinite(number));
  const ring = (item: unknown) => Array.isArray(item) && item.every(position);
  const polygon = (item: unknown) => Array.isArray(item) && item.length > 0 && item.every(ring);
  if (type === "Polygon" && polygon(coordinates)) return { type, coordinates } as ZoneBoundary;
  if (type === "MultiPolygon" && Array.isArray(coordinates) && coordinates.length > 0 && coordinates.every(polygon)) return { type, coordinates } as ZoneBoundary;
  return null;
}

/** Draws a coverage zone (createAdminCoverageZone) or redraws one (updateAdminCoverageZone). */
export async function saveZone(api: MarketSetupApi, fields: Fields): Promise<CommandResult> {
  const common = base(fields);
  if (common === null) return { outcome: invalidFormOutcome(null) };
  const zoneId = text(fields, "zoneId");
  const errors: InputError[] = [];
  const name = requiredText(fields, "name", errors, 100);
  const names = textsFrom(fields, marketLanguages(fields), errors);
  const parsed = json(fields, "boundary", errors, "/boundary");
  const boundary = parsed === null ? null : boundaryFrom(parsed);
  if (parsed !== null && boundary === null) errors.push({ pointer: "/boundary", code: "invalid_geometry" });
  const illustrative = checked(fields, "illustrative");
  const active = checked(fields, "active");
  if (errors.length > 0 || name === undefined || boundary === null) return { outcome: invalidFormOutcome(common.key, errors) };
  if (zoneId.length === 0) {
    const cityId = text(fields, "cityId");
    if (!UUID.test(cityId)) return { outcome: invalidFormOutcome(common.key, [{ pointer: "/cityId", code: "required" }]) };
    const result = await api.createZone(common.code, { cityId, name, names, illustrative, active, boundary }, common.key);
    return result.ok ? done(common.key) : { outcome: failedOutcome(result, common.key) };
  }
  const lock = lockVersion(fields);
  if (!UUID.test(zoneId) || lock === null) return { outcome: invalidFormOutcome(null) };
  const result = await api.updateZone(common.code, zoneId, { lockVersion: lock, name, names, illustrative, active, boundary });
  return result.ok ? done(common.key) : { outcome: failedOutcome(result, common.key) };
}

// --- Market Pack evidence ------------------------------------------------------------------------

/**
 * Records the evidence of an EVIDENCE item (recordAdminMarketPackEvidence): RECORDED, or
 * NOT_APPLICABLE where the item allows it (the backend decides: 422 not_applicable_not_allowed). The
 * lockVersion is the current evidence's, and left out while the item is MISSING.
 */
export async function recordEvidence(api: MarketSetupApi, fields: Fields): Promise<CommandResult> {
  const common = base(fields);
  const item = text(fields, "item");
  const outcome = text(fields, "outcome");
  if (common === null || !ITEM_CODE.test(item) || (outcome !== "RECORDED" && outcome !== "NOT_APPLICABLE")) return { outcome: invalidFormOutcome(null) };
  const errors: InputError[] = [];
  const reference = requiredText(fields, "reference", errors, 200);
  const note = optionalText(fields, "note", errors, 1000);
  if (errors.length > 0 || reference === undefined) return { outcome: invalidFormOutcome(common.key, errors) };
  const lock = lockVersion(fields);
  const result = await api.recordEvidence(common.code, item, withOptional({ outcome, reference }, { note, lockVersion: lock ?? undefined }));
  return result.ok ? done(common.key) : { outcome: failedOutcome(result, common.key) };
}

/** Withdraws an item's evidence (withdrawAdminMarketPackEvidence), with a reason. */
export async function withdrawEvidence(api: MarketSetupApi, fields: Fields): Promise<CommandResult> {
  const common = base(fields);
  const item = text(fields, "item");
  const lock = lockVersion(fields);
  if (common === null || !ITEM_CODE.test(item) || lock === null) return { outcome: invalidFormOutcome(null) };
  const errors: InputError[] = [];
  const reason = requiredText(fields, "reason", errors);
  if (errors.length > 0 || reason === undefined) return { outcome: invalidFormOutcome(common.key, errors) };
  const result = await api.withdrawEvidence(common.code, item, { lockVersion: lock, reason }, common.key);
  return result.ok ? done(common.key) : { outcome: failedOutcome(result, common.key) };
}

// --- Go-live -------------------------------------------------------------------------------------

/** A super admin's go-live request (createAdminGoLiveRequest), with an optional note for the owner. */
export async function requestGoLive(api: MarketSetupApi, fields: Fields): Promise<CommandResult> {
  const common = base(fields);
  if (common === null) return { outcome: invalidFormOutcome(null) };
  const errors: InputError[] = [];
  const note = optionalText(fields, "note", errors);
  if (errors.length > 0) return { outcome: invalidFormOutcome(common.key, errors) };
  const result = await api.createGoLiveRequest(common.code, withOptional({}, { note }), common.key);
  return result.ok ? done(common.key) : { outcome: failedOutcome(result, common.key) };
}

export async function withdrawGoLiveRequest(api: MarketSetupApi, fields: Fields): Promise<CommandResult> {
  const common = base(fields);
  const requestId = text(fields, "requestId");
  const lock = lockVersion(fields);
  if (common === null || !UUID.test(requestId) || lock === null) return { outcome: invalidFormOutcome(null) };
  const errors: InputError[] = [];
  const reason = requiredText(fields, "reason", errors);
  if (errors.length > 0 || reason === undefined) return { outcome: invalidFormOutcome(common.key, errors) };
  const result = await api.withdrawGoLiveRequest(common.code, requestId, { lockVersion: lock, reason }, common.key);
  return result.ok ? done(common.key) : { outcome: failedOutcome(result, common.key) };
}

/**
 * The owner's decision (decideAdminGoLiveRequest). An approval carries `reviewedFingerprint`: the
 * fingerprint of the Market Pack the review page showed the owner (a hidden field of that page),
 * never one read again here, so the owner approves only what they saw. A rejection needs a reason.
 */
export async function decideGoLiveRequest(api: MarketSetupApi, fields: Fields): Promise<CommandResult> {
  const common = base(fields);
  const requestId = text(fields, "requestId");
  const lock = lockVersion(fields);
  const decision = text(fields, "decision");
  if (common === null || !UUID.test(requestId) || lock === null || (decision !== "APPROVE" && decision !== "REJECT")) return { outcome: invalidFormOutcome(null) };
  const errors: InputError[] = [];
  if (decision === "APPROVE") {
    const reviewedFingerprint = text(fields, "reviewedFingerprint");
    if (!FINGERPRINT.test(reviewedFingerprint)) return { outcome: invalidFormOutcome(null) };
    const reason = optionalText(fields, "reason", errors);
    if (errors.length > 0) return { outcome: invalidFormOutcome(common.key, errors) };
    const result = await api.decideGoLiveRequest(common.code, requestId, withOptional({ lockVersion: lock, decision: "APPROVE" as const, reviewedFingerprint }, { reason }), common.key);
    return result.ok ? done(common.key) : { outcome: failedOutcome(result, common.key) };
  }
  const reason = requiredText(fields, "reason", errors);
  if (errors.length > 0 || reason === undefined) return { outcome: invalidFormOutcome(common.key, errors) };
  const result = await api.decideGoLiveRequest(common.code, requestId, { lockVersion: lock, decision: "REJECT", reason }, common.key);
  return result.ok ? done(common.key) : { outcome: failedOutcome(result, common.key) };
}
