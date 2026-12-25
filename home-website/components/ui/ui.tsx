import type { ReactNode } from "react";

import { Icon } from "./Icon";
import type { IconName } from "./icons";
import styles from "./ui.module.css";

export { styles as ui };

export type ButtonVariant = "primary" | "secondary" | "tertiary" | "danger";

/** The class names of a design-system button, for a <button> or a link. */
export function buttonClass(variant: ButtonVariant, options: { fullWidth?: boolean } = {}): string {
  return [styles.button, styles[variant], options.fullWidth ? styles.fullWidth : ""].filter(Boolean).join(" ");
}

export type ChipTone = "neutral" | "brand" | "success" | "warning" | "danger" | "info";

const chipTones: Record<ChipTone, string> = {
  neutral: styles.chipNeutral!,
  brand: styles.chipBrand!,
  success: styles.chipSuccess!,
  warning: styles.chipWarning!,
  danger: styles.chipDanger!,
  info: styles.chipInfo!,
};

/** A status chip: tone, icon and label (Figma "Status chip"; colour is never the only signal). */
export function Chip({ tone, icon, children }: { tone: ChipTone; icon: IconName; children: ReactNode }) {
  return (
    <span className={`${styles.chip} ${chipTones[tone]}`}>
      <Icon name={icon} size={14} />
      {children}
    </span>
  );
}

export type NoticeTone = "info" | "success" | "warning" | "danger";

const noticeTones: Record<NoticeTone, { className: string; icon: IconName }> = {
  info: { className: styles.noticeInfo!, icon: "info" },
  success: { className: styles.noticeSuccess!, icon: "check" },
  warning: { className: styles.noticeWarning!, icon: "clock" },
  danger: { className: styles.noticeDanger!, icon: "alert-circle" },
};

/**
 * An inline message. `role` is "alert" for an error the customer must act on, "status" for a
 * confirmation; either is announced by screen readers when it appears.
 */
export function Notice({
  tone,
  title,
  children,
  role,
  id,
}: {
  tone: NoticeTone;
  title?: string;
  children?: ReactNode;
  role?: "alert" | "status";
  id?: string;
}) {
  const { className, icon } = noticeTones[tone];
  return (
    <div className={`${styles.notice} ${className}`} role={role} id={id}>
      <Icon name={icon} size={20} />
      <div>
        {title !== undefined && <p className="text-label-l">{title}</p>}
        {children !== undefined && <div className="text-body-m">{children}</div>}
      </div>
    </div>
  );
}

/** A field's error line, linked to its input with aria-describedby. */
export function FieldError({ id, children }: { id: string; children: ReactNode }) {
  return (
    <p id={id} className={`text-body-s ${styles.error}`}>
      <Icon name="alert-circle" size={16} />
      <span>{children}</span>
    </p>
  );
}
