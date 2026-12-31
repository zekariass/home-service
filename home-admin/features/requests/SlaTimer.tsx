"use client";

import type { Locale } from "@home-service/i18n/admin";
import { useEffect, useState } from "react";

import { slaState, type DeadlineKind } from "./sla";
import { SlaChip } from "./ui";

const TICK = 30 * 1000;

/**
 * The SLA timer chip, counting down in the browser to the deadline the API gave. The first render
 * uses the server's time (`renderedAt`), so the server's HTML and the hydrated page agree; then it
 * follows the browser's clock every 30 seconds. It is not a live region: a screen reader reads the
 * current value when it reaches the chip, without an announcement every tick. The `<time>` element
 * carries the instant itself.
 */
export function SlaTimer({ locale, kind, dueAt, renderedAt }: { locale: Locale; kind: DeadlineKind; dueAt: string | undefined; renderedAt: number }) {
  const [now, setNow] = useState(renderedAt);
  useEffect(() => {
    if (dueAt === undefined) return;
    const update = () => setNow(Date.now());
    const first = setTimeout(update, 0);
    const timer = setInterval(update, TICK);
    return () => {
      clearTimeout(first);
      clearInterval(timer);
    };
  }, [dueAt]);
  const chip = <SlaChip locale={locale} kind={kind} state={slaState(dueAt, now)} />;
  return dueAt === undefined ? chip : <time dateTime={dueAt}>{chip}</time>;
}
