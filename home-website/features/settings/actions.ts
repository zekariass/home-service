"use server";

import { isLocale, type Locale } from "@home-service/i18n/website";
import { redirect } from "next/navigation";

import { actionAccess } from "@/features/account/access";
import { cancelMyDataRequest, createMyDataRequest, getMyCustomerProfile, updateMyCustomerProfile, type DataRequestKind } from "@/lib/api/customer";
import { IDEMPOTENCY_KEY } from "@/lib/api/http";
import { DEFAULT_LOCALE } from "@/lib/i18n/locale";

import { IDLE_SETTINGS, profileChanges, settingsWriteFailure, type SettingsFormState } from "./outcome";
import { withStepUp } from "./step-up";
import { sameOriginAction } from "@/lib/security/server-action";

/*
 * Profile, preferences and data-protection requests (customer.yaml, `x-implementation: planned`:
 * built against the contract and its mock). Changing the email and making a data request need a
 * step-up (step-up.ts).
 */

function localeOf(formData: FormData): Locale {
  const locale = formData.get("locale");
  return isLocale(locale) ? locale : DEFAULT_LOCALE;
}

function text(formData: FormData, name: string, max = 300): string {
  const value = formData.get(name);
  return typeof value === "string" ? value.slice(0, max) : "";
}

const settingsPath = (locale: Locale) => `/${locale}/account/settings`;

export const saveProfile = sameOriginAction(async function saveProfile(_previous: SettingsFormState, formData: FormData): Promise<SettingsFormState> {
  const locale = localeOf(formData);
  const inputs = { firstName: text(formData, "firstName"), lastName: text(formData, "lastName"), email: text(formData, "email") };
  const access = await actionAccess(locale, settingsPath(locale));
  if (access.kind === "not-configured") return { ...IDLE_SETTINGS, inputs, error: "unavailable" };

  // The changes are computed against the profile as it is now, with the lockVersion the form read.
  const current = await getMyCustomerProfile(access.caller);
  if (!current.ok) return settingsWriteFailure(current.problem, inputs);
  const lockVersion = Number(formData.get("lockVersion"));
  if (!Number.isInteger(lockVersion) || lockVersion < 0) return { ...IDLE_SETTINGS, inputs, error: "generic" };
  const { changes, fieldErrors } = profileChanges({ ...current.data, lockVersion }, inputs);
  if (Object.keys(fieldErrors).length > 0) return { ...IDLE_SETTINGS, inputs, error: "invalid", fieldErrors };
  if (changes === null) return { ...IDLE_SETTINGS, inputs, error: "nothingChanged" };

  const outcome = await withStepUp(access.session, access.caller, formData, inputs, (caller) => updateMyCustomerProfile(caller, changes));
  if (outcome.kind === "form") return outcome.state;
  if (!outcome.result.ok) return settingsWriteFailure(outcome.result.problem, inputs);
  redirect(`${settingsPath(locale)}?status=profile-saved`);
});

const CALENDARS = new Set(["GREGORIAN", "ETHIOPIAN"]);

export const savePreferences = sameOriginAction(async function savePreferences(_previous: SettingsFormState, formData: FormData): Promise<SettingsFormState> {
  const locale = localeOf(formData);
  const language = text(formData, "language", 3);
  const calendarDisplay = text(formData, "calendarDisplay", 20);
  const showLocalTime = formData.get("showLocalTime") === "on";
  const inputs = { language, calendarDisplay, showLocalTime: showLocalTime ? "on" : "" };
  const access = await actionAccess(locale, settingsPath(locale));
  if (access.kind === "not-configured") return { ...IDLE_SETTINGS, inputs, error: "unavailable" };
  const lockVersion = Number(formData.get("lockVersion"));
  if (!/^[a-z]{2,3}$/.test(language) || !CALENDARS.has(calendarDisplay) || !Number.isInteger(lockVersion) || lockVersion < 0) {
    return { ...IDLE_SETTINGS, inputs, error: "invalid" };
  }
  const result = await updateMyCustomerProfile(access.caller, {
    lockVersion,
    language,
    calendarDisplay: calendarDisplay as "GREGORIAN" | "ETHIOPIAN",
    showLocalTime,
  });
  if (!result.ok) return settingsWriteFailure(result.problem, inputs);
  // The website follows the account's language when the website has it.
  const next = isLocale(result.data.language) ? result.data.language : locale;
  redirect(`${settingsPath(next)}?status=preferences-saved`);
});

const KINDS = new Set<DataRequestKind>(["DATA_COPY", "ACCOUNT_DELETION"]);

export const createDataRequest = sameOriginAction(async function createDataRequest(_previous: SettingsFormState, formData: FormData): Promise<SettingsFormState> {
  const locale = localeOf(formData);
  const kind = text(formData, "kind", 30) as DataRequestKind;
  const inputs = { kind };
  const access = await actionAccess(locale, settingsPath(locale));
  if (access.kind === "not-configured") return { ...IDLE_SETTINGS, inputs, error: "unavailable" };
  const key = text(formData, "idempotencyKey", 64);
  if (!KINDS.has(kind) || !IDEMPOTENCY_KEY.test(key)) return { ...IDLE_SETTINGS, inputs, error: "generic" };

  const outcome = await withStepUp(access.session, access.caller, formData, inputs, (caller) => createMyDataRequest(caller, kind, key));
  if (outcome.kind === "form") return outcome.state;
  if (!outcome.result.ok) {
    const failure = settingsWriteFailure(outcome.result.problem, inputs);
    return failure.error === "tooManyChanges" ? { ...failure, error: "tooManyRequests" } : failure;
  }
  redirect(`${settingsPath(locale)}?status=request-created&reference=${encodeURIComponent(outcome.result.data.reference)}`);
});

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export const cancelDataRequest = sameOriginAction(async function cancelDataRequest(formData: FormData): Promise<void> {
  const locale = localeOf(formData);
  const access = await actionAccess(locale, settingsPath(locale));
  const id = text(formData, "dataRequestId", 36);
  const lockVersion = Number(formData.get("lockVersion"));
  if (access.kind === "not-configured" || !UUID.test(id) || !Number.isInteger(lockVersion) || lockVersion < 0) redirect(`${settingsPath(locale)}?status=error`);
  const result = await cancelMyDataRequest(access.caller, id, lockVersion);
  if (result.ok) redirect(`${settingsPath(locale)}?status=request-cancelled`);
  const status =
    result.problem.status === 401 ? "session-ended" : result.problem.status === 409 ? "cannot-cancel" : result.problem.status === 404 ? "not-found" : "error";
  redirect(`${settingsPath(locale)}?status=${status}`);
});
