import styles from "./Icon.module.css";
import { icons, type IconName } from "./icons";

/** A decorative icon from the design (components/ui/icons.ts). Meaning is always carried by text. */
export function Icon({ name, size }: { name: IconName; size: 14 | 16 | 20 | 24 | 28 | 32 }) {
  const icon = icons[name];
  return (
    <span className={styles.box} style={{ width: size, height: size }} aria-hidden="true">
      <span className={styles.drawing} style={{ inset: icon.inset }}>
        <span className={styles.stroke} style={{ inset: icon.outset, maskImage: `url(${icon.src})`, WebkitMaskImage: `url(${icon.src})` }} />
      </span>
    </span>
  );
}
