import { createTranslator, type Locale } from "@home-service/i18n/admin";

import { Money, pickLabel } from "@/features/catalogue/ui";
import { formatInstant } from "@/features/catalogue/time";

import { draftOf, sentOf, wasSent } from "./access";
import type { AdminOffer, AdminOfferVersion } from "./api";
import { visibleAnswers } from "./answers";
import styles from "./requests.module.css";
import { scheduleText } from "./schedule";
import { SlaTimer } from "./SlaTimer";
import { Fact, OfferStatusChip, PricePreview } from "./ui";

/**
 * The request's offer with every version (booking.yaml AdminOffer), newest first, after "Admin /
 * Revised offer v2 / 1440": each version's status, total and times, and, while a revision is open,
 * the version the customer can accept next to the draft that would replace it. The frame's
 * "Change" column is left out: it would be a difference worked out in the browser, and the
 * contract gives none (Follow-ups).
 */
export function OfferVersions({ locale, offer, timeZone, renderedAt }: { locale: Locale; offer: AdminOffer; timeZone: string; renderedAt: number }) {
  const t = createTranslator(locale, "adminRequests");
  const draft = draftOf(offer);
  const sent = sentOf(offer);
  const compareWith = draft === null ? null : (sent ?? offer.versions.find((version) => version.version !== draft.version && wasSent(version)) ?? null);
  return (
    <section className={styles.card} aria-labelledby="offer-versions-title">
      <div className={styles.cardHead}>
        <h2 id="offer-versions-title" className="text-title-s">
          {t("versions.title", { reference: offer.reference })}
        </h2>
        {sent === null ? null : <SlaTimer locale={locale} kind="OFFER_EXPIRY" dueAt={sent.expiresAt} renderedAt={renderedAt} />}
      </div>
      <div className={styles.tableFrame}>
        <table className={`${styles.table} ${styles.versionTable}`}>
          <caption className="visually-hidden">{t("versions.caption")}</caption>
          <thead>
            <tr className={`text-label-s ${styles.head}`}>
              <th scope="col">{t("versions.column.version")}</th>
              <th scope="col">{t("versions.column.total")}</th>
              <th scope="col">{t("versions.column.sent")}</th>
              <th scope="col">{t("versions.column.expires")}</th>
            </tr>
          </thead>
          <tbody>
            {offer.versions.map((version) => (
              <tr key={version.version} className={styles.row}>
                <th scope="row">
                  <OfferStatusChip locale={locale} status={version.status} version={version.version} />
                </th>
                <td className={`text-body-s ${styles.numeric}`}>
                  <Money locale={locale} value={version.price.total} />
                </td>
                <td className="text-body-s">{version.sentAt === undefined ? <span className={styles.tertiary}>{t("versions.notSent")}</span> : formatInstant(locale, version.sentAt, timeZone)}</td>
                <td className="text-body-s">{version.expiresAt === undefined ? <span className={styles.tertiary}>{t("versions.noExpiry")}</span> : formatInstant(locale, version.expiresAt, timeZone)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {draft !== null && compareWith !== null ? (
        <div className={styles.columns}>
          <div className={styles.main}>
            <PricePreview locale={locale} id="compare-sent-title" price={compareWith.price} heading={t("versions.compareSent", { version: compareWith.version })} />
          </div>
          <div className={styles.main}>
            <PricePreview locale={locale} id="compare-draft-title" price={draft.price} heading={t("versions.compareDraft", { version: draft.version })} />
          </div>
        </div>
      ) : null}
      {offer.versions.map((version) => (
        <VersionDetails key={version.version} locale={locale} version={version} timeZone={timeZone} />
      ))}
    </section>
  );
}

/** One version's terms: schedule, provider arrangement, scope, policies, answers and messages. */
function VersionDetails({ locale, version, timeZone }: { locale: Locale; version: AdminOfferVersion; timeZone: string }) {
  const t = createTranslator(locale, "adminRequests");
  const answers = visibleAnswers(locale, version.form);
  return (
    <details className={styles.details}>
      <summary className="text-label-l">{t("versions.details", { version: version.version })}</summary>
      <dl className={styles.facts}>
        <Fact label={t("fact.variant")}>{version.variantCode}</Fact>
        <Fact label={t("fact.agreementKind")}>{t("agreementKind.label", { kind: version.agreementKind })}</Fact>
        <Fact label={t("fact.schedule")}>{t("schedule.withZone", { schedule: scheduleText(locale, version.schedule), zone: version.timeZone })}</Fact>
        <Fact label={t("fact.provider")}>{t("arrangement.label", { kind: version.providerArrangement.kind })}</Fact>
        {version.providerArrangement.providerId === undefined ? null : (
          <Fact label={t("fact.providerId")}>
            <span className={styles.code}>{version.providerArrangement.providerId}</span>
          </Fact>
        )}
        <Fact label={t("fact.inclusions")}>{version.inclusions.length === 0 ? t("fact.none") : version.inclusions.map((item) => pickLabel(locale, item.names) || item.code).join(", ")}</Fact>
        <Fact label={t("fact.exclusions")}>{version.exclusions.length === 0 ? t("fact.none") : version.exclusions.map((item) => pickLabel(locale, item.names) || item.code).join(", ")}</Fact>
        <Fact label={t("fact.policies")}>
          {version.policies.length === 0 ? t("fact.none") : version.policies.map((policy) => t("policy.label", { kind: policy.kind, key: policy.key, version: policy.version })).join(", ")}
        </Fact>
        {answers.map((answer) => (
          <Fact key={answer.questionId} label={answer.questionId}>
            {answer.text}
          </Fact>
        ))}
        {version.messageToCustomer === undefined ? null : <Fact label={t("fact.messageToCustomer")}>{version.messageToCustomer}</Fact>}
        <Fact label={t("fact.created")}>{formatInstant(locale, version.createdAt, timeZone)}</Fact>
        {version.decidedAt === undefined ? null : <Fact label={t("fact.decided")}>{formatInstant(locale, version.decidedAt, timeZone)}</Fact>}
        {version.rejectionReason === undefined ? null : <Fact label={t("fact.rejectionReason")}>{version.rejectionReason}</Fact>}
        {version.withdrawalReason === undefined ? null : <Fact label={t("fact.withdrawalReason")}>{version.withdrawalReason}</Fact>}
        {version.withdrawalMessage === undefined ? null : <Fact label={t("fact.withdrawalMessage")}>{version.withdrawalMessage}</Fact>}
      </dl>
    </details>
  );
}
