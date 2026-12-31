import { createTranslator, type Locale } from "@home-service/i18n/admin";

import { PageHeader } from "@/components/states/States";

import type { MarketSetupAbilities } from "./access";
import type { ServerAction } from "./ActionForm";
import type { ZonesState } from "./load";
import styles from "./market-setup.module.css";
import { Banner, LoadFailureView, MarketHeader, marketHref, StatusChip } from "./ui";
import { CityForm, SubCityForm, ZoneWorkspace } from "./ZoneForms";

export interface ZoneActions {
  readonly city: ServerAction;
  readonly subCity: ServerAction;
  readonly zone: ServerAction;
}

/**
 * Cities, sub-cities and coverage zones (Figma "Admin / Markets / Coverage zones / 1440", node
 * 100:5201): the market's cities with their sub-cities, and its coverage zones drawn on the map.
 * A zone change takes effect when it is saved (markets.yaml COVERAGE ZONES, Q12); the frame's
 * "Publish zones" step and overlap check are not in the contract (Follow-ups).
 */
export function ZonesView({ locale, state, abilities, actions, code }: { locale: Locale; state: ZonesState; abilities: Pick<MarketSetupAbilities, "manageSetup">; actions: ZoneActions; code: string }) {
  const t = createTranslator(locale, "adminMarketSetup");
  if (state.kind === "failed") {
    return <LoadFailureView locale={locale} failure={state} retryHref={marketHref(code, "zones")} header={<PageHeader title={t("zones.title")} />} />;
  }
  const { market, cities, subCities, zones } = state;
  const canManage = abilities.manageSetup;
  return (
    <>
      <MarketHeader locale={locale} market={market} tab="zones" title={t("zones.title")} subtitle={t("zones.subtitle")} />
      <Banner tone="info" title={t("zones.immediateTitle")}>
        <p>{t("zones.immediateBody")}</p>
      </Banner>
      <ZoneWorkspace locale={locale} market={market.code} languages={market.languages} cities={cities} zones={zones} canManage={canManage} action={actions.zone} />
      <section className={styles.card} aria-labelledby="cities-title">
        <h2 id="cities-title" className="text-title-s">
          {t("zones.citiesTitle")}
        </h2>
        {cities.length === 0 ? <p className={`text-body-s ${styles.secondary}`}>{t("zones.noCities")}</p> : null}
        <ul className={styles.lines}>
          {cities.map((city) => (
            <li key={city.id} className={styles.block}>
              <div className={styles.blockHead}>
                <span className={styles.cellStack}>
                  <span className="text-label-l">{city.name}</span>
                  <span className={`text-caption ${styles.secondary}`}>{city.timeZone}</span>
                </span>
                {city.active ? <StatusChip tone="success" label={t("zones.activeChip")} /> : <StatusChip tone="neutral" label={t("zones.inactiveChip")} />}
              </div>
              <ul className={styles.subRows}>
                {(subCities[city.id] ?? []).map((subCity) => (
                  <li key={subCity.id} className={styles.subRow}>
                    <span className="text-body-m">{subCity.name}</span>
                    {subCity.active ? null : <StatusChip tone="neutral" label={t("zones.inactiveChip")} />}
                    {canManage ? (
                      <details className={styles.details}>
                        <summary className={`text-label-m ${styles.link}`}>{t("zones.edit")}</summary>
                        <SubCityForm locale={locale} market={market.code} languages={market.languages} cityId={city.id} subCity={subCity} action={actions.subCity} />
                      </details>
                    ) : null}
                  </li>
                ))}
              </ul>
              {canManage ? (
                <>
                  <details className={styles.details}>
                    <summary className={`text-label-m ${styles.link}`}>{t("zones.addSubCity")}</summary>
                    <SubCityForm locale={locale} market={market.code} languages={market.languages} cityId={city.id} subCity={null} action={actions.subCity} />
                  </details>
                  <details className={styles.details}>
                    <summary className={`text-label-m ${styles.link}`}>{t("zones.editCity", { name: city.name })}</summary>
                    <CityForm locale={locale} market={market.code} languages={market.languages} city={city} action={actions.city} />
                  </details>
                </>
              ) : null}
            </li>
          ))}
        </ul>
        {canManage ? (
          <details className={styles.details}>
            <summary className={`text-label-m ${styles.link}`}>{t("zones.addCity")}</summary>
            <CityForm locale={locale} market={market.code} languages={market.languages} city={null} action={actions.city} />
          </details>
        ) : null}
      </section>
    </>
  );
}
