"use client";

import { createTranslator, type Locale } from "@home-service/i18n/admin";
import { useId, useMemo, useState } from "react";

import { ActionForm, Checkbox, errorsOf, NameFields, TextField, type ServerAction } from "./ActionForm";
import type { City, CoverageZone, InputError, SubCity, ZoneBoundary } from "./api";
import styles from "./market-setup.module.css";
import { fieldErrorText } from "./ui";
import { ZoneMap, type MapZone } from "./ZoneMap";

/*
 * The forms of the cities and coverage zones page: a city, a sub-city, and the zone editor with
 * its map. Each runs one server action through ActionForm (Idempotency-Key per user action,
 * lockVersion from the page); the API validates names, time zones and boundaries.
 */

/** Adds a city or changes one (its name in each language, IANA time zone and whether it is active). */
export function CityForm({ locale, market, languages, city, action }: { locale: Locale; market: string; languages: readonly string[]; city: City | null; action: ServerAction }) {
  const t = createTranslator(locale, "adminMarketSetup");
  const hidden: Record<string, string | number> = city === null ? { market } : { market, cityId: city.id, lockVersion: city.lockVersion };
  return (
    <ActionForm locale={locale} action={action} hidden={hidden}>
      {({ pending, outcome }) => (
        <>
          <div className={styles.fieldGrid}>
            <TextField locale={locale} name="name" label={t("zones.cityName")} errors={errorsOf(outcome)} required maxLength={100} defaultValue={city?.name} />
            <TextField locale={locale} name="timeZone" label={t("zones.cityTimeZone")} hint={t("zones.cityTimeZoneHint")} errors={errorsOf(outcome)} required maxLength={64} defaultValue={city?.timeZone} />
          </div>
          <NameFields locale={locale} languages={languages} values={city?.names} errors={errorsOf(outcome)} />
          <Checkbox name="active" label={t("zones.active")} defaultChecked={city?.active ?? true} />
          <div>
            <button type="submit" className={`text-label-l ${styles.button}`} disabled={pending}>
              {city === null ? t("zones.addCity") : t("zones.saveCity")}
            </button>
          </div>
        </>
      )}
    </ActionForm>
  );
}

/** Adds a sub-city to a city or changes one. */
export function SubCityForm({
  locale,
  market,
  languages,
  cityId,
  subCity,
  action,
}: {
  locale: Locale;
  market: string;
  languages: readonly string[];
  cityId: string;
  subCity: SubCity | null;
  action: ServerAction;
}) {
  const t = createTranslator(locale, "adminMarketSetup");
  const hidden: Record<string, string | number> = subCity === null ? { market, cityId } : { market, cityId, subCityId: subCity.id, lockVersion: subCity.lockVersion };
  return (
    <ActionForm locale={locale} action={action} hidden={hidden}>
      {({ pending, outcome }) => (
        <>
          <TextField locale={locale} name="name" label={t("zones.subCityName")} errors={errorsOf(outcome)} required maxLength={100} defaultValue={subCity?.name} />
          <NameFields locale={locale} languages={languages} values={subCity?.names} errors={errorsOf(outcome)} />
          <Checkbox name="active" label={t("zones.active")} defaultChecked={subCity?.active ?? true} />
          <div>
            <button type="submit" className={`text-label-l ${styles.button}`} disabled={pending}>
              {subCity === null ? t("zones.addSubCity") : t("zones.saveSubCity")}
            </button>
          </div>
        </>
      )}
    </ActionForm>
  );
}

/** The boundary text as a shape the map can show, or null while it is not one. */
export function parseBoundary(text: string): ZoneBoundary | null {
  try {
    const value: unknown = JSON.parse(text);
    if (typeof value !== "object" || value === null) return null;
    const { type, coordinates } = value as { type?: unknown; coordinates?: unknown };
    if ((type === "Polygon" || type === "MultiPolygon") && Array.isArray(coordinates)) return value as ZoneBoundary;
    return null;
  } catch {
    return null;
  }
}

/**
 * The boundary's problems: those the console found (not JSON, not a Polygon or MultiPolygon) and
 * those of the API (422 `invalid_geometry`, `crosses_antimeridian`, `too_many_positions`), with
 * the pointer into the boundary where the API gives one.
 */
export function BoundaryErrors({ locale, id, errors }: { locale: Locale; id: string; errors: readonly InputError[] }) {
  const mine = errors.filter((error) => error.pointer === "/boundary" || error.pointer.startsWith("/boundary/"));
  if (mine.length === 0) return null;
  return (
    <ul id={id} className={`text-body-s ${styles.errorList} ${styles.fieldError}`} role="alert">
      {mine.map((error, index) => (
        <li key={`${error.pointer}-${index}`}>{fieldErrorText(locale, error)}</li>
      ))}
    </ul>
  );
}

/**
 * The zones of the market on the map, and the editor of one zone: pick a zone to redraw it, or
 * start a new one in a city. The boundary is drawn on the map or typed as GeoJSON.
 */
export function ZoneWorkspace({
  locale,
  market,
  languages,
  cities,
  zones,
  canManage,
  action,
}: {
  locale: Locale;
  market: string;
  languages: readonly string[];
  cities: readonly City[];
  zones: readonly CoverageZone[];
  canManage: boolean;
  action: ServerAction;
}) {
  const t = createTranslator(locale, "adminMarketSetup");
  const [selected, setSelected] = useState<string | "new" | null>(null);
  const zone = selected === null || selected === "new" ? null : (zones.find((candidate) => candidate.id === selected) ?? null);
  const mapZones: MapZone[] = useMemo(() => zones.map((item) => ({ id: item.id, name: item.name, boundary: item.boundary })), [zones]);
  const cityName = (id: string) => cities.find((city) => city.id === id)?.name ?? id;
  return (
    <div className={styles.columns}>
      <div className={styles.main}>
        {selected === null ? <ZoneMap locale={locale} zones={mapZones} selected={null} preview={null} /> : null}
        {selected !== null && canManage ? (
          <ZoneEditor key={selected} locale={locale} market={market} languages={languages} cities={cities} zones={mapZones} zone={zone} action={action} onClose={() => setSelected(null)} />
        ) : null}
      </div>
      <aside className={styles.side}>
        <section className={styles.card} aria-labelledby="zone-list-title">
          <div className={styles.sectionHead}>
            <h2 id="zone-list-title" className="text-title-s">
              {t("zones.zonesTitle")}
            </h2>
            {canManage && cities.length > 0 ? (
              <button type="button" className={`text-label-m ${styles.buttonSecondary}`} onClick={() => setSelected("new")}>
                {t("zones.newZone")}
              </button>
            ) : null}
          </div>
          {cities.length === 0 ? <p className={`text-body-s ${styles.secondary}`}>{t("zones.needCity")}</p> : null}
          {zones.length === 0 ? (
            <p className={`text-body-s ${styles.secondary}`}>{t("zones.noZones")}</p>
          ) : (
            <ul className={styles.zoneList}>
              {zones.map((item) => (
                <li key={item.id} className={`${styles.zoneItem} ${item.id === selected ? styles.zoneItemSelected : ""}`}>
                  <span className={styles.cellStack}>
                    <span className="text-label-m">{item.name}</span>
                    <span className={`text-caption ${styles.secondary}`}>
                      {t("zones.zoneFacts", { city: cityName(item.cityId), active: String(item.active), illustrative: String(item.illustrative) })}
                    </span>
                  </span>
                  {canManage ? (
                    <button type="button" className={`text-label-m ${styles.linkButton}`} onClick={() => setSelected(item.id)} aria-label={t("zones.editZone", { name: item.name })}>
                      {t("zones.edit")}
                    </button>
                  ) : null}
                </li>
              ))}
            </ul>
          )}
        </section>
      </aside>
    </div>
  );
}

function ZoneEditor({
  locale,
  market,
  languages,
  cities,
  zones,
  zone,
  action,
  onClose,
}: {
  locale: Locale;
  market: string;
  languages: readonly string[];
  cities: readonly City[];
  zones: readonly MapZone[];
  zone: CoverageZone | null;
  action: ServerAction;
  onClose: () => void;
}) {
  const t = createTranslator(locale, "adminMarketSetup");
  const boundaryId = useId();
  const cityId = useId();
  const [boundary, setBoundary] = useState(zone === null ? "" : JSON.stringify(zone.boundary, null, 2));
  const preview = useMemo(() => parseBoundary(boundary), [boundary]);
  const hidden: Record<string, string | number> = zone === null ? { market } : { market, zoneId: zone.id, lockVersion: zone.lockVersion };
  return (
    <section className={styles.card} aria-labelledby="zone-editor-title">
      <div className={styles.sectionHead}>
        <h2 id="zone-editor-title" className="text-title-s">
          {zone === null ? t("zones.newZoneTitle") : t("zones.editZoneTitle", { name: zone.name })}
        </h2>
        <button type="button" className={`text-label-m ${styles.linkButton}`} onClick={onClose}>
          {t("zones.close")}
        </button>
      </div>
      <ZoneMap locale={locale} zones={zones} selected={zone?.id ?? null} preview={preview} onDraw={(drawn) => setBoundary(JSON.stringify(drawn, null, 2))} />
      <ActionForm locale={locale} action={action} hidden={hidden}>
        {({ pending, outcome }) => {
          const errors = errorsOf(outcome);
          return (
            <>
              {zone === null ? (
                <div className={styles.field}>
                  <label htmlFor={cityId} className="text-label-m">
                    {t("zones.city")}
                  </label>
                  <select id={cityId} name="cityId" required defaultValue="" className={`text-body-m ${styles.select}`}>
                    <option value="" disabled>
                      {t("newMarket.choose")}
                    </option>
                    {cities.map((city) => (
                      <option key={city.id} value={city.id}>
                        {city.name}
                      </option>
                    ))}
                  </select>
                </div>
              ) : null}
              <TextField locale={locale} name="name" label={t("zones.zoneName")} errors={errors} required maxLength={100} defaultValue={zone?.name} />
              <NameFields locale={locale} languages={languages} values={zone?.names} errors={errors} />
              <div className={styles.field}>
                <label htmlFor={boundaryId} className="text-label-m">
                  {t("zones.boundary")}
                </label>
                <textarea
                  id={boundaryId}
                  name="boundary"
                  required
                  spellCheck={false}
                  value={boundary}
                  onChange={(event) => setBoundary(event.target.value)}
                  aria-invalid={errors.some((error) => error.pointer.startsWith("/boundary"))}
                  aria-describedby={`${boundaryId}-note ${boundaryId}-errors`}
                  className={`text-body-s ${styles.textarea} ${styles.codeEditor}`}
                />
                <span id={`${boundaryId}-note`} className={`text-body-s ${styles.secondary}`}>
                  {boundary.length > 0 && preview === null ? t("zones.boundaryUnreadable") : t("zones.boundaryHint")}
                </span>
                <BoundaryErrors locale={locale} id={`${boundaryId}-errors`} errors={errors} />
              </div>
              <Checkbox name="illustrative" label={t("zones.illustrative")} defaultChecked={zone?.illustrative ?? false} />
              <Checkbox name="active" label={t("zones.active")} defaultChecked={zone?.active ?? true} />
              <div>
                <button type="submit" className={`text-label-l ${styles.button}`} disabled={pending}>
                  {zone === null ? t("zones.addZone") : t("zones.saveZone")}
                </button>
              </div>
            </>
          );
        }}
      </ActionForm>
    </section>
  );
}
