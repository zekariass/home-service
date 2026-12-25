import Link from "next/link";
import type { ReactNode } from "react";

import { Icon } from "./Icon";
import styles from "./details.module.css";

export { styles as details };

/*
 * Components of the record pages (Figma "Customer web / Request status" 38:767, "Offer" 38:869 and
 * "Visit day" 29:2614): the breadcrumb trail, the status timeline, label and value rows and the
 * provider avatar. From the tokens only.
 */

export interface Crumb {
  readonly label: string;
  /** Absent for the current page, which is the last crumb. */
  readonly href?: string;
}

/** "My account / Requests / RQ-…": links to the levels above, the current page last. */
export function Breadcrumbs({ label, crumbs }: { label: string; crumbs: readonly Crumb[] }) {
  return (
    <nav aria-label={label}>
      <ol className={`text-label-m ${styles.crumbs}`}>
        {crumbs.map((crumb, index) => (
          <li key={index}>
            {crumb.href === undefined ? (
              <span aria-current="page">{crumb.label}</span>
            ) : (
              <Link href={crumb.href} className={styles.crumbLink}>
                {crumb.label}
              </Link>
            )}
          </li>
        ))}
      </ol>
    </nav>
  );
}

export type TimelineState = "done" | "current" | "upcoming";

export interface TimelineStep {
  readonly key: string;
  readonly state: TimelineState;
  readonly title: string;
  readonly meta?: string;
}

/**
 * Figma "Timeline item" (12:356): one status event, what happened and when. The state is in the
 * text for screen readers (`stateLabels`), never only in the marker's colour.
 */
export function Timeline({ label, steps, stateLabels }: { label: string; steps: readonly TimelineStep[]; stateLabels: Record<TimelineState, string> }) {
  return (
    <ol className={styles.timeline} aria-label={label}>
      {steps.map((step) => (
        <li key={step.key} className={`${styles.step} ${styles[step.state]}`} aria-current={step.state === "current" ? "step" : undefined}>
          <span className={styles.rail} aria-hidden="true">
            <span className={styles.marker}>
              {step.state === "done" && <Icon name="check" size={14} />}
              {step.state === "current" && <Icon name="timeline-current" size={24} />}
            </span>
            <span className={styles.line} />
          </span>
          <span className={styles.event}>
            <span className="text-label-m">
              <span className="visually-hidden">{stateLabels[step.state]}: </span>
              {step.title}
            </span>
            {step.meta !== undefined && <span className={`text-caption ${styles.meta}`}>{step.meta}</span>}
          </span>
        </li>
      ))}
    </ol>
  );
}

/** Label and value rows ("When", "Where"), as a description list. */
export function DetailRows({ rows }: { rows: readonly { readonly label: string; readonly value: ReactNode }[] }) {
  return (
    <dl className={styles.rows}>
      {rows.map((row) => (
        <div key={row.label} className={styles.row}>
          <dt className="text-body-m">{row.label}</dt>
          <dd className="text-label-l">{row.value}</dd>
        </div>
      ))}
    </dl>
  );
}

/**
 * Figma "Avatar" (12:285): the provider's approved photo, else their initial. First name only
 * beside it, never contact details. The photo URL is short-lived and signed (fulfilment.yaml): it
 * goes into the page only, never into a log.
 */
export function Avatar({ name, photoUrl, size }: { name: string; photoUrl?: string; size: "small" | "medium" }) {
  const className = `${styles.avatar} ${size === "medium" ? styles.avatarMedium : styles.avatarSmall}`;
  if (photoUrl !== undefined) {
    // A signed URL from the API, shown as it is: next/image would fetch and cache it on the server.
    // eslint-disable-next-line @next/next/no-img-element
    return <img src={photoUrl} alt="" className={className} referrerPolicy="no-referrer" />;
  }
  return (
    <span className={`${className} text-label-s`} aria-hidden="true">
      {Array.from(name)[0] ?? ""}
    </span>
  );
}
