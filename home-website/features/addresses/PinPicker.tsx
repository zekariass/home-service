"use client";

import { createTranslator, type Locale } from "@home-service/i18n/website";
import { useState } from "react";

import { FieldError, buttonClass, ui } from "@/components/ui/ui";
import styles from "@/features/account/Account.module.css";

import { LATITUDE_INPUT, LONGITUDE_INPUT } from "./form";

type LocateStatus = "idle" | "locating" | "located" | "denied" | "unavailable";

/**
 * The map pin (the address schema's LOCATION field; Figma "06 Address / Map pin", 25:1326): the
 * browser's location, or the coordinates typed in. The two inputs work without JavaScript; the
 * button needs it and the browser's permission.
 *
 * OPEN-QUESTION (D4, maps): no map is shown. A map with a draggable pin needs a tile provider, and
 * every hosted one has terms or costs (OpenStreetMap's own tile servers forbid heavy use), so the
 * choice is the owner's. Until then the pin comes from "Use my location" or typed coordinates.
 */
export function PinPicker({
  locale,
  label,
  required,
  defaultLatitude,
  defaultLongitude,
  error,
}: {
  locale: Locale;
  label: string;
  required: boolean;
  defaultLatitude: string;
  defaultLongitude: string;
  error: string | null;
}) {
  const t = createTranslator(locale, "websiteAccount");
  const [latitude, setLatitude] = useState(defaultLatitude);
  const [longitude, setLongitude] = useState(defaultLongitude);
  const [status, setStatus] = useState<LocateStatus>("idle");

  const locate = () => {
    if (!("geolocation" in navigator)) {
      setStatus("unavailable");
      return;
    }
    setStatus("locating");
    navigator.geolocation.getCurrentPosition(
      (position) => {
        setLatitude(position.coords.latitude.toFixed(6));
        setLongitude(position.coords.longitude.toFixed(6));
        setStatus("located");
      },
      (failure) => setStatus(failure.code === failure.PERMISSION_DENIED ? "denied" : "unavailable"),
      { enableHighAccuracy: true, timeout: 15000, maximumAge: 0 },
    );
  };

  const describedBy = ["pin-hint", error !== null ? "pin-error" : null].filter(Boolean).join(" ");
  return (
    <fieldset className={ui.field} aria-describedby={describedBy}>
      <legend className={`text-label-l ${ui.label}`}>{required ? label : t("form.optional", { label })}</legend>
      <p id="pin-hint" className={`text-body-s ${ui.hint}`}>
        {t("pin.hint")}
      </p>
      <div>
        <button type="button" className={buttonClass("secondary")} onClick={locate} disabled={status === "locating"}>
          {t("pin.useLocation")}
        </button>
      </div>
      <p className={`text-body-s ${ui.hint}`} role="status">
        {status === "locating" ? t("pin.locating") : status === "located" ? t("pin.located") : status === "denied" ? t("pin.denied") : status === "unavailable" ? t("pin.unavailable") : ""}
      </p>
      <div className={styles.pinRow}>
        <div className={ui.field}>
          <label htmlFor="pin-latitude" className={`text-label-m ${ui.label}`}>
            {t("pin.latitude")}
          </label>
          <input
            id="pin-latitude"
            name={LATITUDE_INPUT}
            inputMode="decimal"
            autoComplete="off"
            value={latitude}
            onChange={(event) => setLatitude(event.target.value)}
            className={`text-body-l ${ui.input}`}
            aria-invalid={error !== null}
          />
        </div>
        <div className={ui.field}>
          <label htmlFor="pin-longitude" className={`text-label-m ${ui.label}`}>
            {t("pin.longitude")}
          </label>
          <input
            id="pin-longitude"
            name={LONGITUDE_INPUT}
            inputMode="decimal"
            autoComplete="off"
            value={longitude}
            onChange={(event) => setLongitude(event.target.value)}
            className={`text-body-l ${ui.input}`}
            aria-invalid={error !== null}
          />
        </div>
      </div>
      {error !== null && <FieldError id="pin-error">{error}</FieldError>}
    </fieldset>
  );
}
