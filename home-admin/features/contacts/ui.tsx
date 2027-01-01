import { createTranslator, type Locale } from "@home-service/i18n/admin";

import { Banner } from "@/features/catalogue/ui";
import requestStyles from "@/features/requests/requests.module.css";

import type { InputError } from "./api";
import type { ActionOutcome } from "./outcome";

/*
 * Small presentational pieces of the screens, plain components without hooks, so both server and
 * client components use them and the tests render them to static HTML.
 */

/** The form fields the API's and the console's JSON pointers name. */
const FIELDS: Readonly<Record<string, string>> = {
  "/channel": "channel",
  "/direction": "direction",
  "/participant": "participant",
  "/participant/id": "participant",
  "/outcome": "outcome",
  "/occurredAt": "occurredAt",
  "/summary": "summary",
  "/followUp": "followUp",
  "/followUp/nextAction": "nextAction",
  "/followUp/dueAt": "dueAt",
  "/followUp/ownerId": "ownerId",
  "/ownerId": "ownerId",
  "/note": "note",
};

/** One field problem, from the API or from the console, in words; a code the console does not know is named as it is. */
export function fieldErrorText(locale: Locale, error: InputError): string {
  const t = createTranslator(locale, "adminContacts");
  return t("fieldError.message", { field: t("field.name", { field: FIELDS[error.pointer] ?? "other" }), code: error.code });
}

/** The field problems of one pointer (and the pointers under it). */
export function errorsAt(outcome: ActionOutcome, pointer: string): readonly InputError[] {
  return outcome.status === "failed" ? outcome.errors.filter((error) => error.pointer === pointer || error.pointer.startsWith(`${pointer}/`)) : [];
}

/** A field's error text under it, referenced by the field's `aria-describedby`. */
export function FieldError({ locale, id, errors }: { locale: Locale; id: string; errors: readonly InputError[] }) {
  if (errors.length === 0) return null;
  return (
    <p id={id} className={`text-body-s ${requestStyles.fieldError}`}>
      {errors.map((error) => fieldErrorText(locale, error)).join(" ")}
    </p>
  );
}

/**
 * The translated message for a refused action, with every field problem (owner_not_eligible among
 * them) and the API's correlation ID. The API's own `title` and `detail` are never shown.
 */
export function ProblemBanner({ locale, outcome }: { locale: Locale; outcome: ActionOutcome }) {
  if (outcome.status !== "failed") return null;
  const t = createTranslator(locale, "adminContacts");
  return (
    <Banner tone="error" title={t("problem.title", { kind: outcome.kind })}>
      <p>{t("problem.body", { kind: outcome.kind })}</p>
      {outcome.errors.length === 0 ? null : (
        <ul className={requestStyles.list}>
          {outcome.errors.map((error, index) => (
            <li key={`${error.pointer}-${index}`}>{fieldErrorText(locale, error)}</li>
          ))}
        </ul>
      )}
      {outcome.correlationId === null ? null : <p className="text-caption">{t("problem.reference", { reference: outcome.correlationId })}</p>}
    </Banner>
  );
}

/** A record type in words ("Request"); one the console does not know is "Record". */
export function recordTypeLabel(locale: Locale, recordType: string): string {
  return createTranslator(locale, "adminContacts")("recordType.label", { type: recordType.replace(/[^a-z]/g, "_") });
}

/** The Admin page of a record, where one exists (only requests have one so far). */
export function recordHref(recordType: string, recordId: string): string | null {
  return recordType === "booking.request" ? `/requests/${encodeURIComponent(recordId)}` : null;
}
