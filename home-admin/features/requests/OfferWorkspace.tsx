"use client";

import { createTranslator, type Locale } from "@home-service/i18n/admin";
import { useState } from "react";

import { ActionForm, type ServerAction } from "./ActionForm";
import type { AdminOfferVersion, Schedule } from "./api";
import { AGREEMENT_KINDS, ARRANGEMENT_KINDS, LIMITS, PRICE_CONDITIONS } from "./commands";
import type { DraftDefaults } from "./offer-model";
import type { ActionOutcome } from "./outcome";
import styles from "./requests.module.css";
import { WEEKDAYS } from "./schedule";
import { errorsAt, FieldError, PricePreview } from "./ui";

export interface OfferWorkspaceProps {
  readonly locale: Locale;
  readonly market: string;
  readonly requestId: string;
  /** The offer's identity and lockVersion, or null before the first draft is made. */
  readonly offer: { readonly id: string; readonly reference: string; readonly lockVersion: number } | null;
  /** The open draft version, whose price is the preview. */
  readonly draft: AdminOfferVersion | null;
  /** The SENT version (the one the customer can accept), if any. */
  readonly sent: AdminOfferVersion | null;
  readonly defaults: DraftDefaults;
  /** What the request's and offer's states allow and the staff member may do (access.ts). */
  readonly offered: {
    readonly createOffer: boolean;
    readonly updateDraft: boolean;
    readonly sendDraft: boolean;
    readonly sendBlockedByClarification: boolean;
    readonly discardDraft: boolean;
    readonly revise: boolean;
    readonly withdrawSent: boolean;
  };
  readonly actions: {
    readonly createOffer: ServerAction;
    readonly updateDraft: ServerAction;
    readonly send: ServerAction;
    readonly withdraw: ServerAction;
    readonly revise: ServerAction;
  };
}

/**
 * The offer builder (review frame, "Offer builder" and "Price preview"): the operator's choices
 * for the draft version, its price as the backend calculated it, and sending it. The price is never
 * an input and never worked out here: saving the draft (createOffer, updateOfferDraft) makes the
 * backend price it, and the response is the preview. While the fields hold changes that were not
 * saved, the preview is out of date, so sending is disabled until the draft is saved again.
 */
export function OfferWorkspace(props: OfferWorkspaceProps) {
  const { locale, offered } = props;
  const t = createTranslator(locale, "adminRequests");
  // Which saved state the unsaved edits were made on: a save renders the page again with a new
  // lockVersion, which ends them without an effect.
  const savedState = `${props.offer?.lockVersion ?? "new"}:${props.draft?.version ?? 0}`;
  const [editedOn, setEditedOn] = useState<string | null>(null);
  const dirty = editedOn === savedState;
  const building = offered.createOffer || offered.updateDraft;
  if (!building && !offered.revise && !offered.withdrawSent && !offered.discardDraft && !offered.sendBlockedByClarification) return null;
  return (
    <>
      {building ? (
        <section className={styles.card} aria-labelledby="offer-builder-title">
          <h2 id="offer-builder-title" className="text-title-s">
            {props.draft === null ? t("builder.titleNew") : t("builder.title", { version: props.draft.version })}
          </h2>
          <BuilderForm key={savedState} {...props} onEdit={() => setEditedOn(savedState)} />
        </section>
      ) : null}
      {props.draft !== null ? (
        <PricePreview
          locale={locale}
          id="price-preview-title"
          price={props.draft.price}
          heading={t("price.title")}
          caption={dirty ? t("price.stale") : undefined}
        />
      ) : null}
      {props.draft !== null && props.offer !== null ? <DraftActions {...props} draft={props.draft} offer={props.offer} dirty={dirty} /> : null}
      {/* The SENT version stays withdrawable while a revision is drafted (booking.yaml withdrawOffer). */}
      {props.offer !== null ? <SentActions {...props} offer={props.offer} /> : null}
    </>
  );
}

function scheduleOf(defaults: DraftDefaults): Partial<Record<string, string>> & { type: Schedule["type"] | "" } {
  const schedule = defaults.schedule;
  if (schedule === null) return { type: "" };
  if (schedule.type === "ONE_TIME") return { type: "ONE_TIME", date: schedule.date, startTime: schedule.startTime, durationMinutes: String(schedule.durationMinutes) };
  return {
    type: "WEEKLY",
    startsOn: schedule.startsOn,
    endsOn: schedule.endsOn ?? "",
    startTime: schedule.startTime,
    durationMinutes: String(schedule.durationMinutes),
    intervalWeeks: String(schedule.intervalWeeks),
  };
}

function describedBy(errors: readonly unknown[], errorId: string, hintId?: string): string | undefined {
  if (errors.length > 0) return errorId;
  return hintId;
}

function BuilderForm({ locale, market, requestId, offer, draft, defaults, actions, onEdit }: OfferWorkspaceProps & { onEdit: () => void }) {
  const t = createTranslator(locale, "adminRequests");
  const initial = scheduleOf(defaults);
  const [scheduleType, setScheduleType] = useState<Schedule["type"] | "">(initial.type);
  const [providerKind, setProviderKind] = useState(defaults.providerKind);
  const weeklyDays = defaults.schedule?.type === "WEEKLY" ? defaults.schedule.days : [];
  const hidden: Record<string, string | number> =
    offer === null || draft === null ? { market, requestId } : { market, requestId, offerId: offer.id, lockVersion: offer.lockVersion, offerVersion: draft.version };
  return (
    <ActionForm action={draft === null ? actions.createOffer : actions.updateDraft} hidden={hidden}>
      {({ pending, outcome }) => (
        <div className={styles.form} onChange={onEdit}>
          <div className={styles.fieldGrid}>
            <TextField locale={locale} outcome={outcome} name="variantCode" pointer="/variantCode" label={t("builder.variant")} defaultValue={defaults.variantCode} hint={t("builder.variantHint")} />
            <div className={styles.field}>
              <label htmlFor="offer-agreementKind" className="text-label-m">
                {t("builder.agreementKind")}
              </label>
              <SelectWithError locale={locale} outcome={outcome} id="offer-agreementKind" name="agreementKind" pointer="/agreementKind" defaultValue={defaults.agreementKind} hintId="offer-agreementKind-hint">
                <option value="">{t("builder.choose")}</option>
                {AGREEMENT_KINDS.map((kind) => (
                  <option key={kind} value={kind}>
                    {t("agreementKind.label", { kind })}
                  </option>
                ))}
              </SelectWithError>
              <p id="offer-agreementKind-hint" className={`text-body-s ${styles.secondary}`}>
                {t("builder.agreementKindHint")}
              </p>
            </div>
          </div>
          <fieldset className={styles.choices}>
            <legend className="text-label-m">{t("builder.schedule")}</legend>
            <div className={styles.field}>
              <label htmlFor="offer-scheduleType" className="text-label-m">
                {t("builder.scheduleType")}
              </label>
              <SelectWithError
                locale={locale}
                outcome={outcome}
                id="offer-scheduleType"
                name="scheduleType"
                pointer="/schedule/type"
                value={scheduleType}
                onChange={(value) => setScheduleType(value === "ONE_TIME" || value === "WEEKLY" ? value : "")}
              >
                <option value="">{t("builder.choose")}</option>
                <option value="ONE_TIME">{t("builder.oneTime")}</option>
                <option value="WEEKLY">{t("builder.weekly")}</option>
              </SelectWithError>
            </div>
            {scheduleType === "ONE_TIME" ? (
              <TextField locale={locale} outcome={outcome} name="date" pointer="/schedule/date" type="date" label={t("builder.date")} defaultValue={initial.date ?? ""} />
            ) : null}
            {scheduleType === "WEEKLY" ? (
              <>
                <TextField locale={locale} outcome={outcome} name="startsOn" pointer="/schedule/startsOn" type="date" label={t("builder.startsOn")} defaultValue={initial.startsOn ?? ""} />
                <TextField locale={locale} outcome={outcome} name="endsOn" pointer="/schedule/endsOn" type="date" label={t("builder.endsOn")} defaultValue={initial.endsOn ?? ""} required={false} />
                <TextField locale={locale} outcome={outcome} name="intervalWeeks" pointer="/schedule/intervalWeeks" type="number" label={t("builder.intervalWeeks")} defaultValue={initial.intervalWeeks ?? "1"} />
                <fieldset className={styles.choices} aria-describedby={errorsAt(outcome, "/schedule/days").length > 0 ? "offer-days-error" : undefined}>
                  <legend className="text-label-m">{t("builder.days")}</legend>
                  {WEEKDAYS.map((day) => (
                    <label key={day} className={`text-body-m ${styles.choice}`}>
                      <input type="checkbox" name="days" value={day} defaultChecked={weeklyDays.includes(day)} />
                      {t("schedule.weekday", { day })}
                    </label>
                  ))}
                  <FieldError locale={locale} id="offer-days-error" errors={errorsAt(outcome, "/schedule/days")} />
                </fieldset>
              </>
            ) : null}
            {scheduleType === "" ? null : (
              <>
                <TextField locale={locale} outcome={outcome} name="startTime" pointer="/schedule/startTime" type="time" label={t("builder.startTime")} defaultValue={initial.startTime ?? ""} hint={t("builder.localTime")} />
                <TextField locale={locale} outcome={outcome} name="durationMinutes" pointer="/schedule/durationMinutes" type="number" label={t("builder.duration")} defaultValue={initial.durationMinutes ?? ""} />
              </>
            )}
          </fieldset>
          {/* OPEN-QUESTION (P1.A0-C, Q5; P0.23 Q6): what makes work urgent, same-day or out of hours
              is not defined, so these are the operator's assertion; the backend also sets
              PUBLIC_HOLIDAY from the market's holidays. */}
          <fieldset className={styles.choices} aria-describedby="offer-conditions-hint">
            <legend className="text-label-m">{t("builder.conditions")}</legend>
            {PRICE_CONDITIONS.map((condition) => (
              <label key={condition} className={`text-body-m ${styles.choice}`}>
                <input type="checkbox" name="conditions" value={condition} defaultChecked={defaults.conditions.includes(condition)} />
                {t("condition.label", { condition })}
              </label>
            ))}
            <p id="offer-conditions-hint" className={`text-body-s ${styles.secondary}`}>
              {t("builder.conditionsHint")}
            </p>
          </fieldset>
          <div className={styles.fieldGrid}>
            <div className={styles.field}>
              <label htmlFor="offer-providerArrangement" className="text-label-m">
                {t("builder.provider")}
              </label>
              <SelectWithError
                locale={locale}
                outcome={outcome}
                id="offer-providerArrangement"
                name="providerArrangement"
                pointer="/providerArrangement/kind"
                value={providerKind}
                onChange={(value) => setProviderKind(ARRANGEMENT_KINDS.find((kind) => kind === value) ?? "")}
              >
                <option value="">{t("builder.choose")}</option>
                {ARRANGEMENT_KINDS.map((kind) => (
                  <option key={kind} value={kind}>
                    {t("arrangement.label", { kind })}
                  </option>
                ))}
              </SelectWithError>
            </div>
            {providerKind === "PROVISIONALLY_ALLOCATED" ? (
              <TextField locale={locale} outcome={outcome} name="providerId" pointer="/providerArrangement/providerId" label={t("builder.providerId")} defaultValue={defaults.providerId} hint={t("builder.providerIdHint")} />
            ) : null}
          </div>
          <div className={styles.field}>
            <label htmlFor="offer-messageToCustomer" className="text-label-m">
              {t("builder.message")}
            </label>
            <textarea
              id="offer-messageToCustomer"
              name="messageToCustomer"
              maxLength={LIMITS.messageToCustomer}
              defaultValue={defaults.messageToCustomer}
              className={`text-body-m ${styles.textarea}`}
              aria-invalid={errorsAt(outcome, "/messageToCustomer").length > 0 ? true : undefined}
              aria-describedby={describedBy(errorsAt(outcome, "/messageToCustomer"), "offer-messageToCustomer-error", "offer-messageToCustomer-hint")}
            />
            <p id="offer-messageToCustomer-hint" className={`text-body-s ${styles.secondary}`}>
              {t("builder.messageHint")}
            </p>
            <FieldError locale={locale} id="offer-messageToCustomer-error" errors={errorsAt(outcome, "/messageToCustomer")} />
          </div>
          <div className={styles.buttonRow}>
            <button type="submit" className={`text-label-l ${styles.buttonSecondary} ${styles.grow}`} disabled={pending}>
              {draft === null ? t("builder.create") : t("builder.save")}
            </button>
          </div>
        </div>
      )}
    </ActionForm>
  );
}

function TextField({
  locale,
  outcome,
  name,
  pointer,
  label,
  defaultValue,
  hint,
  type = "text",
  required = true,
}: {
  locale: Locale;
  outcome: ActionOutcome;
  name: string;
  pointer: string;
  label: string;
  defaultValue: string;
  hint?: string;
  type?: "text" | "date" | "time" | "number";
  required?: boolean;
}) {
  const id = `offer-${name}`;
  const errors = errorsAt(outcome, pointer);
  return (
    <div className={styles.field}>
      <label htmlFor={id} className="text-label-m">
        {label}
      </label>
      <input
        id={id}
        name={name}
        type={type}
        required={required}
        defaultValue={defaultValue}
        className={`text-body-m ${styles.input}`}
        min={type === "number" ? 1 : undefined}
        aria-invalid={errors.length > 0 ? true : undefined}
        aria-describedby={describedBy(errors, `${id}-error`, hint === undefined ? undefined : `${id}-hint`)}
      />
      {hint === undefined ? null : (
        <p id={`${id}-hint`} className={`text-body-s ${styles.secondary}`}>
          {hint}
        </p>
      )}
      <FieldError locale={locale} id={`${id}-error`} errors={errors} />
    </div>
  );
}

function SelectWithError({
  locale,
  outcome,
  id,
  name,
  pointer,
  defaultValue,
  value,
  onChange,
  hintId,
  children,
}: {
  locale: Locale;
  outcome: ActionOutcome;
  id: string;
  name: string;
  pointer: string;
  defaultValue?: string;
  value?: string;
  onChange?: (value: string) => void;
  hintId?: string;
  children: React.ReactNode;
}) {
  const errors = errorsAt(outcome, pointer);
  return (
    <>
      <select
        id={id}
        name={name}
        required
        className={`text-body-m ${styles.select}`}
        {...(value === undefined ? { defaultValue } : { value, onChange: (event: React.ChangeEvent<HTMLSelectElement>) => onChange?.(event.target.value) })}
        aria-invalid={errors.length > 0 ? true : undefined}
        aria-describedby={describedBy(errors, `${id}-error`, hintId)}
      >
        {children}
      </select>
      <FieldError locale={locale} id={`${id}-error`} errors={errors} />
    </>
  );
}

/** Sending and discarding the open draft (sendOffer, withdrawOffer on the draft). */
function DraftActions({
  locale,
  market,
  requestId,
  offer,
  draft,
  sent,
  offered,
  actions,
  dirty,
}: OfferWorkspaceProps & { offer: NonNullable<OfferWorkspaceProps["offer"]>; draft: AdminOfferVersion; dirty: boolean }) {
  const t = createTranslator(locale, "adminRequests");
  const hidden = { market, requestId, offerId: offer.id, lockVersion: offer.lockVersion, offerVersion: draft.version };
  return (
    <section className={styles.card} aria-labelledby="send-offer-title">
      <h2 id="send-offer-title" className="text-title-s">
        {t("send.title", { version: draft.version })}
      </h2>
      <p className={`text-body-s ${styles.secondary}`}>{sent === null ? t("send.hintFirst") : t("send.hintReplaces", { sent: sent.version, version: draft.version })}</p>
      {offered.sendBlockedByClarification ? <p className="text-body-s">{t("send.blockedByClarification")}</p> : null}
      {dirty ? (
        <p id="send-dirty" className="text-body-s">
          {t("send.unsaved")}
        </p>
      ) : null}
      {offered.sendDraft ? (
        <ActionForm action={actions.send} hidden={hidden}>
          {({ pending }) => (
            <div className={styles.buttonRow}>
              <button type="submit" className={`text-label-l ${styles.button} ${styles.grow}`} disabled={pending || dirty} aria-describedby={dirty ? "send-dirty" : undefined}>
                {t("send.submit", { version: draft.version })}
              </button>
            </div>
          )}
        </ActionForm>
      ) : null}
      {offered.discardDraft ? (
        <details className={styles.details}>
          <summary className="text-label-l">{t("discard.open", { version: draft.version })}</summary>
          <ActionForm action={actions.withdraw} hidden={{ ...hidden, which: "draft" }}>
            {({ pending, outcome }) => <ReasonFields locale={locale} outcome={outcome} idPrefix="discard" pending={pending} submit={t("discard.submit", { version: draft.version })} />}
          </ActionForm>
        </details>
      ) : null}
    </section>
  );
}

/** With no open draft: start a revision (reviseOffer) or withdraw the SENT version (withdrawOffer). */
function SentActions({ locale, market, requestId, offer, sent, offered, actions }: OfferWorkspaceProps & { offer: NonNullable<OfferWorkspaceProps["offer"]> }) {
  const t = createTranslator(locale, "adminRequests");
  if (!offered.revise && !(offered.withdrawSent && sent !== null)) return null;
  const hidden = { market, requestId, offerId: offer.id, lockVersion: offer.lockVersion };
  return (
    <section className={styles.card} aria-labelledby="offer-actions-title">
      <h2 id="offer-actions-title" className="text-title-s">
        {t("offerActions.title", { reference: offer.reference })}
      </h2>
      {offered.revise ? (
        <ActionForm action={actions.revise} hidden={hidden}>
          {({ pending }) => (
            <>
              <p className={`text-body-s ${styles.secondary}`}>{t("revise.hint")}</p>
              <div>
                <button type="submit" className={`text-label-l ${styles.buttonSecondary}`} disabled={pending}>
                  {t("revise.submit")}
                </button>
              </div>
            </>
          )}
        </ActionForm>
      ) : null}
      {offered.withdrawSent && sent !== null ? (
        <details className={styles.details}>
          <summary className="text-label-l">{t("withdraw.open", { version: sent.version })}</summary>
          <ActionForm action={actions.withdraw} hidden={{ ...hidden, offerVersion: sent.version, which: "sent" }}>
            {({ pending, outcome }) => (
              <>
                <ReasonFields locale={locale} outcome={outcome} idPrefix="withdraw" pending={pending} submit={t("withdraw.submit", { version: sent.version })}>
                  <div className={styles.field}>
                    <label htmlFor="withdraw-message" className="text-label-m">
                      {t("withdraw.message")}
                    </label>
                    <textarea
                      id="withdraw-message"
                      name="messageToCustomer"
                      maxLength={LIMITS.withdrawalMessage}
                      className={`text-body-m ${styles.textarea}`}
                      aria-invalid={errorsAt(outcome, "/messageToCustomer").length > 0 ? true : undefined}
                      aria-describedby={describedBy(errorsAt(outcome, "/messageToCustomer"), "withdraw-message-error", "withdraw-message-hint")}
                    />
                    <p id="withdraw-message-hint" className={`text-body-s ${styles.secondary}`}>
                      {t("withdraw.messageHint")}
                    </p>
                    <FieldError locale={locale} id="withdraw-message-error" errors={errorsAt(outcome, "/messageToCustomer")} />
                  </div>
                </ReasonFields>
              </>
            )}
          </ActionForm>
        </details>
      ) : null}
    </section>
  );
}

/** The internal reason a withdrawal or discard needs, and its submit button. */
function ReasonFields({
  locale,
  outcome,
  idPrefix,
  pending,
  submit,
  children,
}: {
  locale: Locale;
  outcome: ActionOutcome;
  idPrefix: string;
  pending: boolean;
  submit: string;
  children?: React.ReactNode;
}) {
  const t = createTranslator(locale, "adminRequests");
  const errors = errorsAt(outcome, "/reason");
  return (
    <>
      <div className={styles.field}>
        <label htmlFor={`${idPrefix}-reason`} className="text-label-m">
          {t("withdraw.reason")}
        </label>
        <textarea
          id={`${idPrefix}-reason`}
          name="reason"
          required
          maxLength={LIMITS.reason}
          className={`text-body-m ${styles.textarea}`}
          aria-invalid={errors.length > 0 ? true : undefined}
          aria-describedby={describedBy(errors, `${idPrefix}-reason-error`, `${idPrefix}-reason-hint`)}
        />
        <p id={`${idPrefix}-reason-hint`} className={`text-body-s ${styles.secondary}`}>
          {t("withdraw.reasonHint")}
        </p>
        <FieldError locale={locale} id={`${idPrefix}-reason-error`} errors={errors} />
      </div>
      {children}
      <div>
        <button type="submit" className={`text-label-l ${styles.buttonDanger}`} disabled={pending}>
          {submit}
        </button>
      </div>
    </>
  );
}
