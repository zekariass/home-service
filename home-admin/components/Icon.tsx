import { icons, type IconName } from "./icons";
import styles from "./Icon.module.css";

/** A decorative icon from the design (components/icons.ts). Meaning is always carried by text. */
export function Icon({ name, size }: { name: IconName; size: "sm" | "md" | "lg" | 14 | 32 | 36 }) {
  const icon = icons[name];
  const box = typeof size === "number" ? `${size}px` : `var(--size-icon-${size})`;
  return (
    <span className={styles.box} style={{ width: box, height: box }} aria-hidden="true">
      <span className={styles.drawing} style={{ inset: icon.inset }}>
        <span className={styles.stroke} style={{ inset: icon.outset }}>
          {/* Static SVG from public/icons; next/image would add nothing for a vector this size. */}
          {/* eslint-disable-next-line @next/next/no-img-element */}
          <img src={icon.src} alt="" className={styles.image} />
        </span>
      </span>
    </span>
  );
}
