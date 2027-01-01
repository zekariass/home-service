"use client";

import { createTranslator, type Locale } from "@home-service/i18n/admin";
import { useState } from "react";

import requestStyles from "@/features/requests/requests.module.css";

import { ActionForm, type ServerAction } from "./ActionForm";
import { CHANNELS, DIRECTIONS, OUTCOMES, type ContactParticipant, type RecordRef } from "./api";
import { FOLLOW_UP_CHOICES, FOLLOW_UP_TIME, LIMITS, participantValue } from "./commands";
import styles from "./contacts.module.css";
import { errorsAt, FieldError } from "./ui";

export interface LogContactFormProps {
  readonly locale: Locale;
  readonly market: { readonly code: string; readonly timeZone: string };
  readonly record: RecordRef;
  /** The record's own participants the staff member can pick (for a request, its customer); OTHER is always offered. */
  readonly participants: readonly ContactParticipant[];
  /** The `datetime-local` value "when it happened" starts with: the render time in the market's zone. */
  readonly occurredAtDefault: string;
  readonly action: ServerAction;
}

/**
 * "Log a contact" (communications.yaml logAdminContact): channel, direction, who, outcome, when,
 * a summary and an optional follow-up, either "tomorrow at 09:00" in the market's time zone
 * (counted from when the attempt was first sent, so a retry keeps it) or a typed time. A NOTE has no
 * direction, participant or outcome. The form sends an Idempotency-Key that it keeps for retries.
 */
export function LogContactForm({ locale, market, record, participants, occurredAtDefault, action }: LogContactFormProps) {
  const t = createTranslator(locale, "adminContacts");
  const [channel, setChannel] = useState("PHONE");
  const [followUp, setFollowUp] = useState<(typeof FOLLOW_UP_CHOICES)[number]>("none");
  const note = channel === "NOTE";
  const options = [...participants.map(participantValue), "OTHER"];
  return (
    <ActionForm
      locale={locale}
      action={action}
      idempotent
      hidden={{ market: market.code, recordType: record.recordType, recordId: record.recordId }}
      onDone={() => {
        setChannel("PHONE");
        setFollowUp("none");
      }}
    >
      {({ pending, outcome }) => {
        const field = (name: string, pointer: string) => {
          const errors = errorsAt(outcome, pointer);
          return {
            errors,
            props: {
              id: `log-${name}`,
              name,
              "aria-invalid": errors.length > 0 ? true : undefined,
              "aria-describedby": errors.length > 0 ? `log-${name}-error` : undefined,
            },
          };
        };
        const channelField = field("channel", "/channel");
        const direction = field("direction", "/direction");
        const participant = field("participant", "/participant");
        const result = field("outcome", "/outcome");
        const occurredAt = field("occurredAt", "/occurredAt");
        const summary = field("summary", "/summary");
        const nextAction = field("nextAction", "/followUp/nextAction");
        const dueAt = field("followUpAt", "/followUp/dueAt");
        const followUpErrors = [...errorsAt(outcome, "/followUp/ownerId"), ...errorsAt(outcome, "/followUp").filter((error) => error.pointer === "/followUp")];
        return (
          <>
            <div className={requestStyles.fieldGrid}>
              <div className={requestStyles.field}>
                <label htmlFor="log-channel" className="text-label-m">
                  {t("log.channel")}
                </label>
                <select {...channelField.props} value={channel} onChange={(event) => setChannel(event.target.value)} className={`text-body-m ${requestStyles.select}`}>
                  {CHANNELS.map((value) => (
                    <option key={value} value={value}>
                      {t("channel.label", { channel: value })}
                    </option>
                  ))}
                </select>
                <FieldError locale={locale} id="log-channel-error" errors={channelField.errors} />
              </div>
              {note ? null : (
                <div className={requestStyles.field}>
                  <label htmlFor="log-direction" className="text-label-m">
                    {t("log.direction")}
                  </label>
                  <select {...direction.props} required defaultValue="" className={`text-body-m ${requestStyles.select}`}>
                    <option value="" disabled>
                      {t("log.choose")}
                    </option>
                    {DIRECTIONS.map((value) => (
                      <option key={value} value={value}>
                        {t("direction.label", { direction: value })}
                      </option>
                    ))}
                  </select>
                  <FieldError locale={locale} id="log-direction-error" errors={direction.errors} />
                </div>
              )}
              {note ? null : (
                <div className={requestStyles.field}>
                  <label htmlFor="log-participant" className="text-label-m">
                    {t("log.participant")}
                  </label>
                  <select {...participant.props} required defaultValue="" className={`text-body-m ${requestStyles.select}`}>
                    <option value="" disabled>
                      {t("log.choose")}
                    </option>
                    {options.map((value) => (
                      <option key={value} value={value}>
                        {t("participant.option", { type: value.split(":")[0] })}
                      </option>
                    ))}
                  </select>
                  <FieldError locale={locale} id="log-participant-error" errors={participant.errors} />
                </div>
              )}
              {note ? null : (
                <div className={requestStyles.field}>
                  <label htmlFor="log-outcome" className="text-label-m">
                    {t("log.outcome")}
                  </label>
                  <select {...result.props} required defaultValue="" className={`text-body-m ${requestStyles.select}`}>
                    <option value="" disabled>
                      {t("log.choose")}
                    </option>
                    {OUTCOMES.map((value) => (
                      <option key={value} value={value}>
                        {t("outcome.label", { outcome: value })}
                      </option>
                    ))}
                  </select>
                  <FieldError locale={locale} id="log-outcome-error" errors={result.errors} />
                </div>
              )}
              <div className={requestStyles.field}>
                <label htmlFor="log-occurredAt" className="text-label-m">
                  {t("log.occurredAt")}
                </label>
                <input
                  {...occurredAt.props}
                  type="datetime-local"
                  required
                  defaultValue={occurredAtDefault}
                  aria-describedby={occurredAt.errors.length > 0 ? "log-occurredAt-error" : "log-occurredAt-hint"}
                  className={`text-body-m ${requestStyles.input}`}
                />
                <p id="log-occurredAt-hint" className={`text-body-s ${requestStyles.secondary}`}>
                  {t("log.occurredAtHint", { timeZone: market.timeZone })}
                </p>
                <FieldError locale={locale} id="log-occurredAt-error" errors={occurredAt.errors} />
              </div>
            </div>
            <div className={requestStyles.field}>
              <label htmlFor="log-summary" className="text-label-m">
                {t("log.summary")}
              </label>
              <textarea
                {...summary.props}
                required={note}
                maxLength={LIMITS.summary}
                aria-describedby={summary.errors.length > 0 ? "log-summary-error" : "log-summary-hint"}
                className={`text-body-m ${requestStyles.textarea}`}
              />
              <p id="log-summary-hint" className={`text-body-s ${requestStyles.secondary}`}>
                {t("log.summaryHint")}
              </p>
              <FieldError locale={locale} id="log-summary-error" errors={summary.errors} />
            </div>
            <fieldset className={styles.choiceGroup}>
              <legend className="text-label-m">{t("log.followUp")}</legend>
              {FOLLOW_UP_CHOICES.map((choice) => (
                <label key={choice} className={`text-body-m ${styles.choice}`}>
                  <input type="radio" name="followUp" value={choice} checked={followUp === choice} onChange={() => setFollowUp(choice)} />
                  {choice === "none" ? t("log.followUpNone") : choice === "tomorrow" ? t("log.followUpTomorrow", { time: FOLLOW_UP_TIME, timeZone: market.timeZone }) : t("log.followUpCustom")}
                </label>
              ))}
              <FieldError locale={locale} id="log-followUp-error" errors={followUpErrors} />
            </fieldset>
            {followUp === "custom" ? (
              <div className={requestStyles.field}>
                <label htmlFor="log-followUpAt" className="text-label-m">
                  {t("log.followUpAt")}
                </label>
                <input
                  {...dueAt.props}
                  type="datetime-local"
                  required
                  aria-describedby={dueAt.errors.length > 0 ? "log-followUpAt-error" : "log-followUpAt-hint"}
                  className={`text-body-m ${requestStyles.input}`}
                />
                <p id="log-followUpAt-hint" className={`text-body-s ${requestStyles.secondary}`}>
                  {t("log.followUpAtHint", { timeZone: market.timeZone })}
                </p>
                <FieldError locale={locale} id="log-followUpAt-error" errors={dueAt.errors} />
              </div>
            ) : followUp === "tomorrow" ? (
              <FieldError locale={locale} id="log-followUpAt-error" errors={dueAt.errors} />
            ) : null}
            {followUp === "none" ? null : (
              <div className={requestStyles.field}>
                <label htmlFor="log-nextAction" className="text-label-m">
                  {t("log.nextAction")}
                </label>
                <input
                  {...nextAction.props}
                  type="text"
                  required
                  maxLength={LIMITS.nextAction}
                  autoComplete="off"
                  aria-describedby={nextAction.errors.length > 0 ? "log-nextAction-error" : "log-nextAction-hint"}
                  className={`text-body-m ${requestStyles.input}`}
                />
                <p id="log-nextAction-hint" className={`text-body-s ${requestStyles.secondary}`}>
                  {t("log.nextActionHint")}
                </p>
                <FieldError locale={locale} id="log-nextAction-error" errors={nextAction.errors} />
              </div>
            )}
            <div>
              <button type="submit" className={`text-label-l ${requestStyles.button}`} disabled={pending}>
                {t("log.submit")}
              </button>
            </div>
          </>
        );
      }}
    </ActionForm>
  );
}
