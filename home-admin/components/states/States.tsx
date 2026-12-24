import Link from "next/link";
import type { ReactNode } from "react";

import { Icon } from "@/components/Icon";
import type { IconName } from "@/components/icons";

import styles from "./States.module.css";

/** Page title and subtitle (Title L and Body M, as in the admin frames). */
export function PageHeader({ title, subtitle }: { title: string; subtitle?: string }) {
  return (
    <div className={styles.header}>
      <h1 className="text-title-l">{title}</h1>
      {subtitle === undefined ? null : <p className={`text-body-m ${styles.secondary}`}>{subtitle}</p>}
    </div>
  );
}

/** Empty state (Components, node 12:357): say what will appear and offer the next step. */
export function EmptyState({ icon, title, body, action }: { icon: IconName; title: string; body: string; action?: { label: string; href: string } }) {
  return (
    <section className={styles.panel} aria-labelledby="empty-state-title">
      <span className={`${styles.illustration} ${styles.brand}`}>
        <Icon name={icon} size={32} />
      </span>
      <h2 id="empty-state-title" className="text-title-s">
        {title}
      </h2>
      <p className={`text-body-m ${styles.secondary}`}>{body}</p>
      {action === undefined ? null : (
        <Link href={action.href} className={`text-label-l ${styles.primaryButton}`}>
          {action.label}
        </Link>
      )}
    </section>
  );
}

/** Error state (States page, "Error · could not load"): plain words, a retry and a short reference. */
export function ErrorState({
  title,
  body,
  retry,
  reference,
}: {
  title: string;
  body: string;
  /** A link that reloads the page, or (in an error boundary) a button that calls `onRetry`. */
  retry?: { label: string; href: string } | { label: string; onRetry: () => void };
  /** "Error reference … (share with support)", when the API gave a correlation ID. */
  reference?: ReactNode;
}) {
  return (
    <section className={styles.panel} role="alert" aria-labelledby="error-state-title">
      <span className={`${styles.illustration} ${styles.danger}`}>
        <Icon name="alert-circle-large" size={36} />
      </span>
      <h2 id="error-state-title" className="text-title-l">
        {title}
      </h2>
      <p className={`text-body-m ${styles.secondary}`}>{body}</p>
      {retry === undefined ? null : "href" in retry ? (
        <Link href={retry.href} className={`text-label-l ${styles.primaryButton}`}>
          <Icon name="refresh" size="md" />
          {retry.label}
        </Link>
      ) : (
        <button type="button" onClick={retry.onRetry} className={`text-label-l ${styles.primaryButton}`}>
          <Icon name="refresh" size="md" />
          {retry.label}
        </button>
      )}
      {reference === undefined ? null : <p className={`text-caption ${styles.secondary}`}>{reference}</p>}
    </section>
  );
}

/** Loading skeleton bar (States page, "Loading skeleton"). */
export function SkeletonBar({ width, height = "sm" }: { width: string; height?: "sm" | "md" }) {
  return <span className={`${styles.skeleton} ${height === "md" ? styles.skeletonMd : styles.skeletonSm}`} style={{ width }} />;
}
