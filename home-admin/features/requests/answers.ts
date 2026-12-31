import { createTranslator, type Locale } from "@home-service/i18n/admin";

import type { AdminAnsweredForm } from "./api";

/*
 * A request's or offer version's form answers, as the review page lists them. Safeguarding
 * answers (questions the form marks `child_or_elderly`, Design §5.5, §12.2, §12.4) are left out of
 * the response by the API for staff without `booking.view-safeguarding-details`, and
 * `withheldQuestions` names every such question of the form version (booking.yaml
 * AdminAnsweredForm). The console also drops any answer to a question listed there, so a
 * withheld answer is never shown even if a response held one by mistake. Answers may hold
 * personal data: they are rendered, never logged.
 */

export interface AnswerRow {
  readonly questionId: string;
  readonly text: string;
}

function valueText(locale: Locale, value: unknown): string {
  const t = createTranslator(locale, "adminRequests");
  if (typeof value === "boolean") return t("answers.boolean", { value: String(value) });
  if (typeof value === "number" || typeof value === "string") return String(value);
  if (Array.isArray(value)) return value.map((item) => valueText(locale, item)).join(", ");
  if (value === null || value === undefined) return t("answers.empty");
  return JSON.stringify(value);
}

/** The answers the page shows, in the order the API gave them, without any withheld question's. */
export function visibleAnswers(locale: Locale, form: AdminAnsweredForm | undefined): AnswerRow[] {
  if (form === undefined) return [];
  const withheld = new Set(form.withheldQuestions ?? []);
  return Object.entries(form.answers)
    .filter(([questionId]) => !withheld.has(questionId))
    .map(([questionId, value]) => ({ questionId, text: valueText(locale, value) }));
}

/** The safeguarding questions whose answers the API withheld from this staff member. */
export function withheldQuestions(form: AdminAnsweredForm | undefined): readonly string[] {
  return form?.withheldQuestions ?? [];
}
