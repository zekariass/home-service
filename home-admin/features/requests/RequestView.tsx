import { createTranslator, type Locale } from "@home-service/i18n/admin";
import Link from "next/link";

import { ErrorState, PageHeader, SkeletonBar } from "@/components/states/States";
import { Banner } from "@/features/catalogue/ui";
import { formatInstant } from "@/features/catalogue/time";

import { draftOf, requestActions, sentOf, type RequestAbilities } from "./access";
import { ActionNoticeProvider, type ServerAction } from "./ActionForm";
import type { AdminRequest } from "./api";
import { visibleAnswers, withheldQuestions } from "./answers";
import type { RequestState } from "./load";
import { draftDefaults } from "./offer-model";
import { OfferVersions } from "./OfferVersions";
import { OfferWorkspace } from "./OfferWorkspace";
import { LoadFailure } from "./QueueView";
import styles from "./requests.module.css";
import { ReviewActions } from "./ReviewActions";
import { scheduleText } from "./schedule";
import { SlaTimer } from "./SlaTimer";
import { Fact, RequestStatusChip } from "./ui";

export interface RequestPageActions {
  readonly startReview: ServerAction;
  readonly requestClarification: ServerAction;
  readonly decline: ServerAction;
  readonly createOffer: ServerAction;
  readonly updateDraft: ServerAction;
  readonly send: ServerAction;
  readonly withdraw: ServerAction;
  readonly revise: ServerAction;
}

function Breadcrumb({ locale, current }: { locale: Locale; current: string }) {
  const t = createTranslator(locale, "adminRequests");
  return (
    <nav aria-label={t("breadcrumb.label")}>
      <ol className={`text-body-s ${styles.breadcrumb}`}>
        <li>
          <Link href="/requests" className={styles.link}>
            {t("navigation.label")}
          </Link>
        </li>
        <li aria-hidden="true">/</li>
        <li aria-current="page">{current}</li>
      </ol>
    </nav>
  );
}

/**
 * The review of one request, after "Admin / Request review and offer builder / 1440": what the
 * customer asked for (main column) and the review actions, offer builder, price preview and
 * sending (side column), with the SLA timer in the header and the offer's versions below. Each
 * action's outcome is announced at the top of the page, which takes the focus.
 */
export function RequestView({
  locale,
  state,
  abilities,
  market,
  renderedAt,
  actions,
  requestId,
}: {
  locale: Locale;
  state: RequestState;
  abilities: RequestAbilities;
  market: { readonly code: string; readonly timeZone: string };
  renderedAt: number;
  actions: RequestPageActions;
  requestId: string;
}) {
  const t = createTranslator(locale, "adminRequests");
  if (state.kind === "failed") {
    return (
      <LoadFailure
        locale={locale}
        failure={state}
        retryHref={`/requests/${encodeURIComponent(requestId)}`}
        header={
          <>
            <Breadcrumb locale={locale} current={t("request.unknown")} />
            <PageHeader title={t("request.unknown")} />
          </>
        }
      />
    );
  }
  const { request, offer, offerFailure } = state;
  const allowed = requestActions(request, offer);
  const draft = draftOf(offer);
  const sent = sentOf(offer);
  // Without the offer, the page cannot tell which offer actions apply: it offers none.
  const offerKnown = offerFailure === null;
  return (
    <ActionNoticeProvider locale={locale}>
      <Breadcrumb locale={locale} current={request.reference} />
      <div className={styles.headerRow}>
        <div className={styles.headerText}>
          <PageHeader title={t("request.title", { reference: request.reference, service: request.serviceCode })} subtitle={subtitle(locale, request, market.timeZone)} />
        </div>
        <div className={styles.headerActions}>
          <RequestStatusChip locale={locale} status={request.status} />
          {request.slaKind === undefined ? null : <span className={`text-caption ${styles.secondary}`}>{t("sla.kind", { kind: request.slaKind })}</span>}
          {request.slaKind === undefined ? null : <SlaTimer locale={locale} kind={request.slaKind} dueAt={request.slaDueAt} renderedAt={renderedAt} />}
        </div>
      </div>
      <div className={styles.columns}>
        <div className={styles.main}>
          <RequestFacts locale={locale} request={request} timeZone={market.timeZone} />
          <SafeguardingNotice locale={locale} questions={withheldQuestions(request.form)} />
          {request.clarification === undefined ? null : (
            <section className={styles.card} aria-labelledby="clarification-title">
              <h2 id="clarification-title" className="text-title-s">
                {t("clarification.title")}
              </h2>
              <dl className={styles.facts}>
                <Fact label={t("clarification.asked", { at: formatInstant(locale, request.clarification.requestedAt, market.timeZone) })}>{request.clarification.message}</Fact>
                <Fact label={request.clarification.respondedAt === undefined ? t("clarification.noAnswer") : t("clarification.answered", { at: formatInstant(locale, request.clarification.respondedAt, market.timeZone) })}>
                  {request.clarification.response ?? <span aria-hidden="true">—</span>}
                </Fact>
              </dl>
            </section>
          )}
          {offerFailure !== null ? (
            <ErrorState
              title={t("offer.loadErrorTitle")}
              body={t("offer.loadErrorBody")}
              retry={{ label: createTranslator(locale, "adminShell")("errors.retry"), href: `/requests/${request.id}` }}
              reference={offerFailure.correlationId === null ? undefined : createTranslator(locale, "adminShell")("errors.reference", { reference: offerFailure.correlationId })}
            />
          ) : null}
          {offer === null ? null : <OfferVersions locale={locale} offer={offer} timeZone={market.timeZone} renderedAt={renderedAt} />}
        </div>
        <div className={styles.side}>
          {abilities.manageRequests ? (
            <ReviewActions
              locale={locale}
              market={market.code}
              requestId={request.id}
              lockVersion={request.lockVersion}
              resuming={request.status === "CLARIFICATION_REQUIRED"}
              offered={{ startReview: allowed.startReview, requestClarification: allowed.requestClarification, decline: allowed.decline }}
              actions={{ startReview: actions.startReview, requestClarification: actions.requestClarification, decline: actions.decline }}
            />
          ) : null}
          {abilities.manageOffers && offerKnown ? (
            <OfferWorkspace
              locale={locale}
              market={market.code}
              requestId={request.id}
              offer={offer === null ? null : { id: offer.id, reference: offer.reference, lockVersion: offer.lockVersion }}
              draft={draft}
              sent={sent}
              defaults={draftDefaults(request, draft)}
              offered={allowed}
              actions={{ createOffer: actions.createOffer, updateDraft: actions.updateDraft, send: actions.send, withdraw: actions.withdraw, revise: actions.revise }}
            />
          ) : null}
          {!abilities.manageRequests && !abilities.manageOffers ? <Banner tone="info" title={t("request.readOnlyTitle")}>{t("request.readOnlyBody")}</Banner> : null}
          {abilities.manageOffers && offerKnown && !allowed.createOffer && offer === null && request.status !== "UNDER_REVIEW" ? (
            <Banner tone="info" title={t("offer.notYetTitle")}>{t("offer.notYetBody", { status: request.status })}</Banner>
          ) : null}
        </div>
      </div>
    </ActionNoticeProvider>
  );
}

function subtitle(locale: Locale, request: AdminRequest, timeZone: string): string {
  const t = createTranslator(locale, "adminRequests");
  const source = t("source.label", { source: request.source });
  if (request.submittedAt === undefined) return t("request.subtitleDraft", { source });
  return t("request.subtitle", { at: formatInstant(locale, request.submittedAt, timeZone), source });
}

/** "What the customer asked for": the request's details as staff see them (answers without the withheld ones). */
function RequestFacts({ locale, request, timeZone }: { locale: Locale; request: AdminRequest; timeZone: string }) {
  const t = createTranslator(locale, "adminRequests");
  const answers = visibleAnswers(locale, request.form);
  const address = Object.entries(request.serviceAddress?.values ?? {});
  return (
    <section className={styles.card} aria-labelledby="request-facts-title">
      <h2 id="request-facts-title" className="text-title-s">
        {t("request.factsTitle")}
      </h2>
      <dl className={styles.facts}>
        <Fact label={t("fact.service")}>{request.serviceCode}</Fact>
        <Fact label={t("fact.variant")}>{request.variantCode ?? t("fact.notGiven")}</Fact>
        <Fact label={t("fact.model")}>{request.model === undefined ? t("fact.notGiven") : t("model.label", { model: request.model })}</Fact>
        <Fact label={t("fact.preferredSchedule")}>{request.preferredSchedule === undefined ? t("fact.notGiven") : scheduleText(locale, request.preferredSchedule)}</Fact>
        {answers.map((answer) => (
          <Fact key={answer.questionId} label={answer.questionId}>
            {answer.text}
          </Fact>
        ))}
        {request.form === undefined ? null : <Fact label={t("fact.formVersion")}>{t("fact.formVersionValue", { version: request.form.formVersion })}</Fact>}
        {address.map(([key, value]) => (
          <Fact key={`address-${key}`} label={t("fact.address", { field: key })}>
            {value}
          </Fact>
        ))}
        {request.recipient === undefined ? null : (
          <Fact label={t("fact.recipient")}>
            {request.recipient.type === "CONTACT" ? t("fact.recipientContact", { name: request.recipient.name, phone: request.recipient.phoneNumber }) : t("fact.recipientCustomer")}
          </Fact>
        )}
        {request.customerNotes === undefined ? null : <Fact label={t("fact.customerNotes")}>{request.customerNotes}</Fact>}
        <Fact label={t("fact.customer")}>
          <span className={styles.code}>{request.customerId}</span>
        </Fact>
        {request.offerExpectedBy === undefined ? null : <Fact label={t("fact.offerExpectedBy")}>{formatInstant(locale, request.offerExpectedBy, timeZone)}</Fact>}
      </dl>
    </section>
  );
}

/**
 * The safeguarding questions whose answers the API withheld (booking.yaml AdminAnsweredForm):
 * named, never answered, whether or not the customer answered them (Q18 c).
 */
function SafeguardingNotice({ locale, questions }: { locale: Locale; questions: readonly string[] }) {
  const t = createTranslator(locale, "adminRequests");
  if (questions.length === 0) return null;
  return (
    <Banner tone="info" title={t("safeguarding.title")}>
      <p>{t("safeguarding.body", { count: questions.length })}</p>
      <ul className={styles.list}>
        {questions.map((question) => (
          <li key={question} className={styles.code}>
            {question}
          </li>
        ))}
      </ul>
    </Banner>
  );
}

/** The review page while it loads: skeletons in the two-column layout (States page). */
export function RequestLoading({ locale }: { locale: Locale }) {
  const t = createTranslator(locale, "adminRequests");
  return (
    <>
      <PageHeader title={t("request.loading")} />
      <div className={styles.columns} role="status" aria-label={t("loading.request")}>
        <div className={styles.main}>
          <div className={styles.card}>
            {[0, 1, 2, 3, 4].map((row) => (
              <SkeletonBar key={row} width={`${80 - row * 10}%`} />
            ))}
          </div>
        </div>
        <div className={styles.side}>
          <div className={styles.card}>
            <SkeletonBar width="40%" height="md" />
            <SkeletonBar width="70%" />
            <SkeletonBar width="60%" />
          </div>
        </div>
      </div>
    </>
  );
}
