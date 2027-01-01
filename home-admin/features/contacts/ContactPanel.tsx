import { createTranslator, type Locale } from "@home-service/i18n/admin";
import Link from "next/link";

import { Icon } from "@/components/Icon";
import { formatInstant } from "@/features/catalogue/time";
import { Banner, StatusChip, type Tone } from "@/features/catalogue/ui";
import requestStyles from "@/features/requests/requests.module.css";

import type { ContactAbilities } from "./access";
import { ActionNoticeProvider, type ServerAction } from "./ActionForm";
import type { Contact, ContactOutcome, ContactParticipant, RecordRef, TimelineItem } from "./api";
import styles from "./contacts.module.css";
import type { ContactsState, Failure, PanelParams, PanelState, TimelineState } from "./load";
import { LogContactForm } from "./LogContactForm";

export interface ContactPanelProps {
  readonly locale: Locale;
  readonly record: RecordRef;
  readonly market: { readonly code: string; readonly timeZone: string };
  readonly abilities: ContactAbilities;
  readonly state: PanelState;
  readonly params: PanelParams;
  /** The record page's path, for the paging links (their query holds only the API's cursors). */
  readonly basePath: string;
  /** The record's own participants for the log form (for a request, its customer). */
  readonly participants: readonly ContactParticipant[];
  /** The `datetime-local` value the log form's "when it happened" starts with. */
  readonly occurredAtDefault: string;
  readonly logContact: ServerAction;
}

/**
 * The contact panel of a record page, after "Admin / Booking record / Contact panel and timeline /
 * 1440" (Design §8.4, §8.5): the record's timeline, its communication log and the contact panel
 * with "Log a contact". Reusable on every record page: it takes the record's type and ID. Each part
 * shows only with its permission (the API enforces them too), and nothing in it puts free text in a
 * URL or the console.
 */
export function ContactPanel(props: ContactPanelProps) {
  const { locale, record, market, abilities, state } = props;
  const t = createTranslator(locale, "adminContacts");
  if (!abilities.viewTimelines && !abilities.viewContacts) return null;
  return (
    <ActionNoticeProvider locale={locale}>
      <div className={styles.panelRow}>
        {state.timeline === null ? null : (
          <section className={`${requestStyles.card} ${styles.timelineCard}`} aria-labelledby="timeline-title">
            <h2 id="timeline-title" className="text-title-s">
              {t("timeline.title")}
            </h2>
            <TimelineSection {...props} timeline={state.timeline} />
          </section>
        )}
        {state.contacts === null ? null : (
          <section className={styles.logColumn} aria-labelledby="contacts-title">
            <h2 id="contacts-title" className="text-title-s">
              {t("contacts.title")}
            </h2>
            <ContactsSection {...props} contacts={state.contacts} />
          </section>
        )}
        {abilities.viewContacts ? (
          <section className={`${requestStyles.card} ${styles.contactCard}`} aria-labelledby="contact-panel-title">
            <h2 id="contact-panel-title" className="text-title-s">
              {t("panel.title")}
            </h2>
            <p className={`text-body-s ${requestStyles.secondary}`}>{t("panel.hint")}</p>
            {abilities.recordContacts ? (
              <details className={styles.logDetails}>
                <summary className={`text-label-m ${styles.logSummary}`}>
                  <Icon name="plus-brand" size="sm" />
                  {t("log.open")}
                </summary>
                <LogContactForm locale={locale} market={market} record={record} participants={props.participants} occurredAtDefault={props.occurredAtDefault} action={props.logContact} />
              </details>
            ) : (
              <p className={`text-body-s ${requestStyles.secondary}`}>{t("panel.readOnly")}</p>
            )}
          </section>
        ) : null}
      </div>
    </ActionNoticeProvider>
  );
}

function pageHref(basePath: string, params: PanelParams, change: Partial<PanelParams>): string {
  const next = { ...params, ...change };
  const query = new URLSearchParams();
  if (next.timelineCursor !== null) query.set("timelineCursor", next.timelineCursor);
  if (next.contactsCursor !== null) query.set("contactsCursor", next.contactsCursor);
  const text = query.toString();
  return text === "" ? basePath : `${basePath}?${text}`;
}

function PartFailure({ locale, failure }: { locale: Locale; failure: Failure }) {
  const t = createTranslator(locale, "adminContacts");
  const kind = failure.status === 404 ? "notFound" : failure.status === 403 ? "forbidden" : "other";
  return (
    <Banner tone="error" title={t("loadError.title", { kind })} role="alert">
      <p>{t("loadError.body", { kind })}</p>
      {failure.correlationId === null ? null : <p className="text-caption">{t("loadError.reference", { reference: failure.correlationId })}</p>}
    </Banner>
  );
}

function Pager({ older, newest, olderLabel, newestLabel }: { older: string | null; newest: string | null; olderLabel: string; newestLabel: string }) {
  if (older === null && newest === null) return null;
  return (
    <div className={requestStyles.buttonRow}>
      {newest === null ? null : (
        <Link href={newest} className={`text-label-m ${requestStyles.link}`}>
          {newestLabel}
        </Link>
      )}
      {older === null ? null : (
        <Link href={older} className={`text-label-m ${requestStyles.link}`}>
          {olderLabel}
        </Link>
      )}
    </div>
  );
}

function TimelineSection({ locale, market, params, basePath, timeline }: ContactPanelProps & { timeline: TimelineState }) {
  const t = createTranslator(locale, "adminContacts");
  if (timeline.kind === "failed") return <PartFailure locale={locale} failure={timeline} />;
  return (
    <>
      <p className={`text-caption ${requestStyles.secondary}`}>{t("timeline.caption", { timeZone: market.timeZone })}</p>
      {timeline.relatedRecordsTruncated ? (
        <Banner tone="info" title={t("timeline.truncatedTitle")}>
          {t("timeline.truncatedBody")}
        </Banner>
      ) : null}
      {timeline.items.length === 0 ? (
        // A page can be empty while older ones are not (the API filters after paging): then the
        // record is not empty, and only the paging link is offered.
        <p className={`text-body-s ${requestStyles.secondary}`}>{t(timeline.nextCursor === null ? "timeline.empty" : "timeline.emptyPage")}</p>
      ) : (
        <ol className={styles.timeline}>
          {timeline.items.map((item) => (
            <TimelineEntry key={item.id} locale={locale} item={item} timeZone={market.timeZone} />
          ))}
        </ol>
      )}
      <Pager
        older={timeline.nextCursor === null ? null : pageHref(basePath, params, { timelineCursor: timeline.nextCursor })}
        newest={params.timelineCursor === null ? null : pageHref(basePath, params, { timelineCursor: null })}
        olderLabel={t("timeline.older")}
        newestLabel={t("timeline.newest")}
      />
    </>
  );
}

/**
 * One event (Timeline item, Components node 12:356): what happened, when, and who or what did it.
 * Only codes are shown: translated where the contract names them (kind, actor, channel, direction,
 * outcome), as they are otherwise (status and event codes of every module). A reason that is not a
 * code is never sent; the item only says one was given.
 */
function TimelineEntry({ locale, item, timeZone }: { locale: Locale; item: TimelineItem; timeZone: string }) {
  const t = createTranslator(locale, "adminContacts");
  const contact = item.kind === "CONTACT";
  const kind = t("timeline.kind", { kind: item.kind });
  const title = contact || item.toStatus === undefined ? kind : t("timeline.heading", { kind, status: item.toStatus });
  return (
    <li className={styles.timelineItem}>
      <span className={styles.rail} aria-hidden="true">
        <span className={styles.marker}>
          <Icon name="check-on-brand-small" size={14} />
        </span>
        <span className={styles.line} />
      </span>
      <div className={styles.event}>
        <p className="text-label-m">{title}</p>
        {contact ? (
          <p className={`text-caption ${requestStyles.secondary}`}>
            {t("timeline.contact", {
              direction: item.direction ?? "none",
              channel: t("channel.label", { channel: item.channel ?? "other" }),
              hasOutcome: item.outcome === undefined ? "no" : "yes",
              outcome: item.outcome === undefined ? "" : t("outcome.label", { outcome: item.outcome }),
            })}
          </p>
        ) : item.event === undefined || item.toStatus === undefined ? null : (
          <p className={`text-caption ${requestStyles.code}`}>
            {t("timeline.transition", { hasFrom: item.fromStatus === undefined ? "no" : "yes", event: item.event, from: item.fromStatus ?? "", to: item.toStatus })}
          </p>
        )}
        <p className={`text-caption ${requestStyles.secondary}`}>{t("timeline.meta", { at: formatInstant(locale, item.occurredAt, timeZone), actor: t("actor.label", { actor: item.actorType }) })}</p>
        {item.source === undefined ? null : <p className={`text-caption ${requestStyles.secondary}`}>{t("timeline.source", { source: item.source })}</p>}
        {item.reasonCode === undefined ? null : <p className={`text-caption ${requestStyles.secondary}`}>{t("timeline.reason", { reason: item.reasonCode })}</p>}
        {item.reasonCode === undefined && item.reasonGiven === true ? (
          <p className={`text-caption ${styles.reasonGiven}`}>
            <Icon name="info" size={14} />
            {t("timeline.reasonGiven")}
          </p>
        ) : null}
      </div>
    </li>
  );
}

function ContactsSection({ locale, market, params, basePath, contacts }: ContactPanelProps & { contacts: ContactsState }) {
  const t = createTranslator(locale, "adminContacts");
  if (contacts.kind === "failed") return <PartFailure locale={locale} failure={contacts} />;
  return (
    <>
      {contacts.items.length === 0 ? (
        <p className={`text-body-s ${requestStyles.secondary}`}>{t(contacts.nextCursor === null ? "contacts.empty" : "contacts.emptyPage")}</p>
      ) : (
        <ul className={styles.entries}>
          {contacts.items.map((contact) => (
            <ContactEntry key={contact.id} locale={locale} contact={contact} timeZone={market.timeZone} />
          ))}
        </ul>
      )}
      <Pager
        older={contacts.nextCursor === null ? null : pageHref(basePath, params, { contactsCursor: contacts.nextCursor })}
        newest={params.contactsCursor === null ? null : pageHref(basePath, params, { contactsCursor: null })}
        olderLabel={t("contacts.older")}
        newestLabel={t("contacts.newest")}
      />
    </>
  );
}

/** The Status chip's tones (node 12:188): success done, warning awaiting, danger failed. */
const OUTCOME_TONE: Partial<Record<ContactOutcome, Tone>> = {
  REACHED: "success",
  RESOLVED: "success",
  PROVIDER_ACCEPTED: "success",
  NO_ANSWER: "warning",
  BUSY: "warning",
  CALL_BACK_REQUESTED: "warning",
  CLARIFICATION_NEEDED: "warning",
  PROVIDER_DECLINED: "danger",
  ESCALATED: "danger",
};

/** One communication log entry (Contact log entry, Components node 17:1002). */
function ContactEntry({ locale, contact, timeZone }: { locale: Locale; contact: Contact; timeZone: string }) {
  const t = createTranslator(locale, "adminContacts");
  return (
    <li className={styles.entry}>
      {/* The phone mark is for a call or message; a note was not a contact with anyone. */}
      {contact.channel === "NOTE" ? null : (
        <span className={styles.channel} aria-hidden="true">
          <Icon name="phone-brand-small" size="sm" />
        </span>
      )}
      <div className={styles.entryBody}>
        <div className={styles.entryTop}>
          <p className="text-label-m">
            {t("contact.title", {
              direction: contact.direction ?? "none",
              channel: t("channel.label", { channel: contact.channel }),
              participant: contact.participant === undefined ? "none" : t("participant.label", { type: contact.participant.type }),
            })}
          </p>
          <p className={`text-caption ${requestStyles.secondary}`}>{formatInstant(locale, contact.occurredAt, timeZone)}</p>
        </div>
        <div className={requestStyles.chips}>
          {contact.outcome === undefined ? null : <StatusChip tone={OUTCOME_TONE[contact.outcome] ?? "neutral"} label={t("outcome.label", { outcome: contact.outcome })} />}
          <span className={`text-caption ${requestStyles.secondary}`}>{t("contact.recordedBy", { id: contact.recordedBy })}</span>
        </div>
        {contact.summary === undefined ? (
          <p className={`text-body-s ${requestStyles.tertiary}`}>{t("contact.summaryErased")}</p>
        ) : (
          <p className={`text-body-s ${styles.summary}`}>{contact.summary}</p>
        )}
        {contact.followUpTaskId === undefined ? null : <p className={`text-label-s ${styles.nextAction}`}>{t("contact.followUp")}</p>}
      </div>
    </li>
  );
}
