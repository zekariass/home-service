"use client";

import { Icon } from "@/components/Icon";

import styles from "./MarketSwitcher.module.css";

export interface MarketOption {
  readonly code: string;
  /** "Ethiopia · ETB": the market's translated name and its currency (the design's Market chip). */
  readonly label: string;
}

/**
 * The design's Market chip as a market switcher. A native select lies over the chip, so it works
 * with the keyboard and screen readers; choosing a market submits the form to the `selectMarket`
 * server action, which remembers it for the X-Market header. Without JavaScript the Switch button
 * submits it.
 */
export function MarketSwitcher({
  action,
  options,
  selected,
  label,
  applyLabel,
}: {
  action: (formData: FormData) => Promise<void>;
  options: readonly MarketOption[];
  selected: string;
  label: string;
  applyLabel: string;
}) {
  const current = options.find((option) => option.code === selected) ?? options[0];
  return (
    <form action={action} className={styles.form}>
      <span className={styles.chip}>
        <Icon name="pin" size="sm" />
        <span className={`text-label-m ${styles.value}`}>{current?.label}</span>
        <Icon name="chevron-down" size={14} />
        <select
          name="market"
          aria-label={label}
          defaultValue={selected}
          className={styles.select}
          onChange={(event) => event.currentTarget.form?.requestSubmit()}
        >
          {options.map((option) => (
            <option key={option.code} value={option.code}>
              {option.label}
            </option>
          ))}
        </select>
      </span>
      <noscript>
        <button type="submit" className={`text-label-s ${styles.apply}`}>
          {applyLabel}
        </button>
      </noscript>
    </form>
  );
}
