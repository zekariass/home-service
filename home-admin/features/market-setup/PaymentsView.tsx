import { createTranslator, type Locale } from "@home-service/i18n/admin";
import Link from "next/link";

import { EmptyState, PageHeader } from "@/components/states/States";

import type { IntegrationAdapter, MarketText, MessagingContent, PaymentsContent, PayoutsContent, SecretReference, SettingsReference, SettingsVersion } from "./api";
import type { PaymentsState, RoutingSection, RoutingSectionState } from "./load";
import styles from "./market-setup.module.css";
import { formatMoney } from "./money";
import { ReferenceChip, sectionHref, versionHref } from "./SettingsView";
import { Banner, LoadFailureView, MarketHeader, marketHref, sectionName, StatusChip, VersionStatusChip } from "./ui";

/*
 * Payment methods and routing (Figma "Admin / Markets / Payments and routing / 1440", node
 * 98:4954): the `payments`, `payouts` and `messaging` sections as they are in effect, or as the
 * open draft has them, with the adapters this deployment has. Credentials are shown only as the
 * names of secrets in the market's namespace (`markets/<code>/...`), each present or missing as
 * the API reports it; the console never asks for, receives or shows a secret value. Changes are
 * made as a new version of the section (its settings page). The frame's "Run test payment" and
 * "Run test payout" belong to billing and ledger (not in this contract: Follow-ups).
 */

const enabledChip = (locale: Locale, enabled: boolean) => {
  const t = createTranslator(locale, "adminMarketSetup");
  return enabled ? <StatusChip tone="success" label={t("payments.enabled")} /> : <StatusChip tone="neutral" label={t("payments.disabled")} />;
};

/** The version the screen shows: the open draft if there is one (what staff are setting up), else the one in effect. */
function shown(state: RoutingSectionState): { readonly version: SettingsVersion; readonly which: "open" | "inEffect" } | null {
  if (state.open !== null) return { version: state.open, which: "open" };
  if (state.inEffect !== null) return { version: state.inEffect, which: "inEffect" };
  return null;
}

/**
 * A credential: its secret's name (and key ID), present or missing. Never any other property.
 * The API's reference for it is the one at its JSON `pointer` into the content (for example
 * `/gateways/0/credentials`); its `name` carries `#keyId` for a keyed secret, so names don't join.
 */
export function Credential({ locale, secret, pointer, references }: { locale: Locale; secret: SecretReference | undefined; pointer: string; references: readonly SettingsReference[] }) {
  const t = createTranslator(locale, "adminMarketSetup");
  if (secret === undefined) return <span className={`text-body-s ${styles.secondary}`}>{t("payments.noCredentials")}</span>;
  const reference = references.find((candidate) => candidate.kind === "SECRET" && candidate.pointer === pointer);
  return (
    <span className={styles.cellStack}>
      <span className={`text-caption ${styles.code}`}>{secret.secretName}</span>
      {secret.keyId === undefined ? null : <span className={`text-caption ${styles.secondary}`}>{t("payments.keyId", { keyId: secret.keyId })}</span>}
      {reference === undefined ? <StatusChip tone="neutral" label={t("payments.unchecked")} /> : <ReferenceChip locale={locale} available={reference.available} />}
    </span>
  );
}

function namesOf(locale: Locale, names: readonly MarketText[]): string {
  const list = new Intl.ListFormat(locale, { style: "narrow", type: "unit" });
  return list.format(names.map((name) => `${name.text} (${name.language})`));
}

const limitsOf = (minimum: unknown, maximum: unknown) => (minimum !== undefined && maximum !== undefined ? "both" : minimum !== undefined ? "minimum" : maximum !== undefined ? "maximum" : "none");

function adapterName(adapters: readonly IntegrationAdapter[], code: string): string {
  return adapters.find((adapter) => adapter.code === code)?.name ?? code;
}

export function PaymentsView({ locale, state, code, now }: { locale: Locale; state: PaymentsState; code: string; now: Date }) {
  const t = createTranslator(locale, "adminMarketSetup");
  if (state.kind === "failed") {
    return <LoadFailureView locale={locale} failure={state} retryHref={marketHref(code, "payments")} header={<PageHeader title={t("payments.title")} />} />;
  }
  const { market, sections, adapters } = state;
  return (
    <>
      <MarketHeader locale={locale} market={market} tab="payments" title={t("payments.title")} subtitle={t("payments.subtitle")} />
      <Banner tone="info" title={t("payments.secretsTitle")}>
        <p>{t("payments.secretsBody", { prefix: `markets/${market.code.toLowerCase()}/` })}</p>
      </Banner>
      {(["payments", "payouts", "messaging"] as const satisfies readonly RoutingSection[]).map((name) => {
        const current = shown(sections[name]);
        return (
          <section key={name} className={styles.card} aria-labelledby={`routing-${name}-title`}>
            <div className={styles.sectionHead}>
              <div>
                <h2 id={`routing-${name}-title`} className="text-title-s">
                  {sectionName(locale, name)}
                </h2>
                <p className={`text-body-s ${styles.secondary}`}>{current === null ? t("payments.noVersion") : t("payments.showing", { which: current.which, version: current.version.version })}</p>
              </div>
              <span className={styles.chips}>
                {current === null ? null : <VersionStatusChip locale={locale} version={current.version} now={now} />}
                <Link
                  className={`text-label-m ${styles.link}`}
                  href={current === null ? sectionHref(market.code, name) : versionHref(market.code, name, current.version.versionId)}
                >
                  {t("payments.change")}
                </Link>
              </span>
            </div>
            {current === null ? null : name === "payments" ? (
              <PaymentsSection locale={locale} content={current.version.content as PaymentsContent} references={current.version.references} adapters={adapters} />
            ) : name === "payouts" ? (
              <PayoutsSection locale={locale} content={current.version.content as PayoutsContent} references={current.version.references} adapters={adapters} />
            ) : (
              <MessagingSection locale={locale} content={current.version.content as MessagingContent} references={current.version.references} adapters={adapters} />
            )}
          </section>
        );
      })}
      <Adapters locale={locale} adapters={adapters} />
    </>
  );
}

function PaymentsSection({ locale, content, references, adapters }: { locale: Locale; content: PaymentsContent; references: readonly SettingsReference[]; adapters: readonly IntegrationAdapter[] }) {
  const t = createTranslator(locale, "adminMarketSetup");
  return (
    <>
      <p className="text-body-s">{t("payments.feeTreatment", { treatment: content.feeTreatment })}</p>
      <h3 className="text-label-l">{t("payments.methodsTitle")}</h3>
      {content.methods.length === 0 ? (
        <EmptyState icon="edit" title={t("payments.noMethodsTitle")} body={t("payments.noMethodsBody")} />
      ) : (
        <div className={styles.tableFrame}>
          <table className={styles.table}>
            <caption className="visually-hidden">{t("payments.methodsTitle")}</caption>
            <thead>
              <tr className={`text-label-s ${styles.head}`}>
                <th scope="col">{t("payments.column", { column: "method" })}</th>
                <th scope="col">{t("payments.column", { column: "group" })}</th>
                <th scope="col">{t("payments.column", { column: "routes" })}</th>
                <th scope="col">{t("payments.column", { column: "limits" })}</th>
                <th scope="col">{t("payments.column", { column: "status" })}</th>
              </tr>
            </thead>
            <tbody>
              {content.methods.map((method) => (
                <tr key={method.code} className={styles.row}>
                  <th scope="row">
                    <span className={`text-label-m ${styles.cellStack}`}>
                      {method.code}
                      <span className={`text-caption ${styles.secondary}`}>{namesOf(locale, method.names)}</span>
                    </span>
                  </th>
                  <td className="text-body-s">
                    <span className={styles.cellStack}>
                      {t("payments.group", { group: method.group })}
                      <span className={`text-caption ${styles.secondary}`}>{t("payments.customerAction", { action: method.customerAction })}</span>
                    </span>
                  </td>
                  <td className="text-body-s">
                    {method.routes.length === 0 ? (
                      <StatusChip tone="danger" icon="alert-circle" label={t("payments.notRouted")} />
                    ) : (
                      <ol className={styles.errorList}>
                        {method.routes.map((route, index) => (
                          <li key={`${route.gateway}-${index}`}>{t("payments.route", { gateway: route.gateway, method: route.gatewayMethod ?? "", hasMethod: String(route.gatewayMethod !== undefined) })}</li>
                        ))}
                      </ol>
                    )}
                  </td>
                  <td className="text-body-s">
                    {t("payments.limits", {
                      limits: limitsOf(method.minimumAmount, method.maximumAmount),
                      minimum: method.minimumAmount === undefined ? "" : formatMoney(locale, method.minimumAmount),
                      maximum: method.maximumAmount === undefined ? "" : formatMoney(locale, method.maximumAmount),
                    })}
                  </td>
                  <td>{enabledChip(locale, method.enabled)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      <h3 className="text-label-l">{t("payments.gatewaysTitle")}</h3>
      {content.gateways.length === 0 ? (
        <p className={`text-body-s ${styles.secondary}`}>{t("settings.none")}</p>
      ) : (
        <div className={styles.tableFrame}>
          <table className={styles.table}>
            <caption className="visually-hidden">{t("payments.gatewaysTitle")}</caption>
            <thead>
              <tr className={`text-label-s ${styles.head}`}>
                <th scope="col">{t("payments.column", { column: "gateway" })}</th>
                <th scope="col">{t("payments.column", { column: "credentials" })}</th>
                <th scope="col">{t("payments.column", { column: "webhook" })}</th>
                <th scope="col">{t("payments.column", { column: "status" })}</th>
              </tr>
            </thead>
            <tbody>
              {content.gateways.map((gateway, index) => (
                <tr key={gateway.code} className={styles.row}>
                  <th scope="row">
                    <span className={`text-label-m ${styles.cellStack}`}>
                      {gateway.code}
                      <span className={`text-caption ${styles.secondary}`}>{adapterName(adapters, gateway.adapter)}</span>
                    </span>
                  </th>
                  <td>
                    <Credential locale={locale} secret={gateway.credentials} pointer={`/gateways/${index}/credentials`} references={references} />
                  </td>
                  <td>
                    <Credential locale={locale} secret={gateway.webhookSigningSecret} pointer={`/gateways/${index}/webhookSigningSecret`} references={references} />
                  </td>
                  <td>{enabledChip(locale, gateway.enabled)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </>
  );
}

function PayoutsSection({ locale, content, references, adapters }: { locale: Locale; content: PayoutsContent; references: readonly SettingsReference[]; adapters: readonly IntegrationAdapter[] }) {
  const t = createTranslator(locale, "adminMarketSetup");
  if (content.channels.length === 0) return <p className={`text-body-s ${styles.secondary}`}>{t("settings.none")}</p>;
  return (
    <ul className={styles.lines}>
      {content.channels.map((channel, index) => (
        <li key={channel.code} className={styles.line}>
          <span className={styles.cellStack}>
            <span className="text-label-m">{channel.code}</span>
            <span className={`text-caption ${styles.secondary}`}>
              {t("payments.payoutKind", { kind: channel.kind })} · {adapterName(adapters, channel.adapter)} · {namesOf(locale, channel.names)}
            </span>
          </span>
          <Credential locale={locale} secret={channel.credentials} pointer={`/channels/${index}/credentials`} references={references} />
          {enabledChip(locale, channel.enabled)}
        </li>
      ))}
    </ul>
  );
}

function MessagingSection({ locale, content, references, adapters }: { locale: Locale; content: MessagingContent; references: readonly SettingsReference[]; adapters: readonly IntegrationAdapter[] }) {
  const t = createTranslator(locale, "adminMarketSetup");
  if (content.senders.length === 0) return <p className={`text-body-s ${styles.secondary}`}>{t("settings.none")}</p>;
  return (
    <ul className={styles.lines}>
      {content.senders.map((sender, index) => (
        <li key={`${sender.channel}-${index}`} className={styles.line}>
          <span className={styles.cellStack}>
            <span className="text-label-m">{t("payments.channel", { channel: sender.channel })}</span>
            <span className={`text-caption ${styles.secondary}`}>
              {adapterName(adapters, sender.adapter)}
              {sender.senderId === undefined ? "" : ` · ${t("payments.senderId", { senderId: sender.senderId })}`}
            </span>
          </span>
          <Credential locale={locale} secret={sender.credentials} pointer={`/senders/${index}/credentials`} references={references} />
          {enabledChip(locale, sender.enabled)}
        </li>
      ))}
    </ul>
  );
}

/** The integration adapters this deployment has (listAdminIntegrationAdapters); a section may name only these. */
function Adapters({ locale, adapters }: { locale: Locale; adapters: readonly IntegrationAdapter[] }) {
  const t = createTranslator(locale, "adminMarketSetup");
  const list = new Intl.ListFormat(locale, { style: "long", type: "conjunction" });
  return (
    <section className={styles.card} aria-labelledby="adapters-title">
      <h2 id="adapters-title" className="text-title-s">
        {t("adapters.title")}
      </h2>
      {adapters.length === 0 ? (
        <p className={`text-body-s ${styles.secondary}`}>{t("adapters.none")}</p>
      ) : (
        <ul className={styles.lines}>
          {adapters.map((adapter) => (
            <li key={`${adapter.kind}-${adapter.code}`} className={styles.line}>
              <span className={styles.cellStack}>
                <span className="text-label-m">{adapter.name}</span>
                <span className={`text-caption ${styles.secondary}`}>
                  {t("adapters.kind", { kind: adapter.kind })} · <span className={styles.code}>{adapter.code}</span>
                </span>
              </span>
              <span className="text-caption">{list.format(adapter.capabilities.map((capability) => t("adapters.capability", { capability })))}</span>
              {adapter.testOnly ? <StatusChip tone="warning" label={t("adapters.testOnly")} /> : null}
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
