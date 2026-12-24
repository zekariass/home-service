"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";

import { Icon } from "@/components/Icon";
import { activeIcon, type IconName } from "@/components/icons";

import styles from "./SideNavigation.module.css";

export interface SideNavigationItem {
  readonly id: string;
  readonly href: string;
  readonly label: string;
  readonly icon: IconName;
}

/** Whether a menu item is the current page: its route or a page below it. */
export function isCurrent(href: string, pathname: string): boolean {
  return pathname === href || pathname.startsWith(`${href}/`);
}

/** The design's Side nav item list (Components, node 17:810): only the items the server allowed. */
export function SideNavigation({ items, label }: { items: readonly SideNavigationItem[]; label: string }) {
  const pathname = usePathname();
  return (
    <nav aria-label={label}>
      <ul className={styles.list}>
        {items.map((item) => {
          const current = isCurrent(item.href, pathname);
          return (
            <li key={item.id}>
              <Link
                href={item.href}
                className={`text-label-m ${styles.item} ${current ? styles.current : ""}`}
                aria-current={current ? "page" : undefined}
              >
                <Icon name={current ? activeIcon(item.icon) : item.icon} size="md" />
                <span className={styles.label}>{item.label}</span>
              </Link>
            </li>
          );
        })}
      </ul>
    </nav>
  );
}
