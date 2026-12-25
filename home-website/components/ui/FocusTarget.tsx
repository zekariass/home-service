"use client";

import { useEffect, useRef, type ReactNode } from "react";

import styles from "./details.module.css";

/**
 * Moves the keyboard focus to its content when it appears: the result of a server action (an
 * error, or the confirmation after a redirect), so a keyboard or screen-reader user lands on what
 * happened instead of at the top of the page or on a button that is gone. `focusKey` changes with
 * every new result, so a second error is focused again. Without JavaScript the page reloads and
 * the notice's role (alert or status) announces it.
 */
export function FocusTarget({ focusKey, children }: { focusKey: string | number; children: ReactNode }) {
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    ref.current?.focus();
  }, [focusKey]);
  return (
    <div ref={ref} tabIndex={-1} className={styles.focusTarget}>
      {children}
    </div>
  );
}
