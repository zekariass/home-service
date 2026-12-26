"use client";

import { useRouter } from "next/navigation";
import { useEffect, useState } from "react";

/*
 * The waiting screens follow the attempt by short polling (billing.yaml "STATUS POLLING"): the page
 * is read again from the server every `pollAfterSeconds` while the attempt is not final, and the
 * server stops sending the poller when it is. With JavaScript this is `router.refresh()`, which
 * re-renders the page in place: the focus stays where it is, and the screen's live region
 * (AttemptView) announces a new state. Without JavaScript the page carries a
 * `<meta http-equiv="refresh">` inside <noscript> instead (AttemptView). Either is switched off by
 * the page's "Stop automatic updates" link (WCAG 2.2.2), which renders the page without them.
 */

/** Refreshes the page every `seconds` (at least 2) while it is shown and the tab is visible. */
export function StatusPoller({ seconds }: { seconds: number }) {
  const router = useRouter();
  useEffect(() => {
    const interval = Math.max(2, Math.min(seconds, 60)) * 1000;
    const timer = window.setInterval(() => {
      if (document.visibilityState === "visible") router.refresh();
    }, interval);
    return () => window.clearInterval(timer);
  }, [router, seconds]);
  return null;
}

function mmss(left: number): string {
  const minutes = Math.floor(left / 60);
  const seconds = left % 60;
  return `${minutes}:${String(seconds).padStart(2, "0")}`;
}

/**
 * The approve-on-phone countdown (Figma "Mobile-money prompt" 41:132), from the seconds the server
 * computed when it rendered the page, so the browser's clock does not matter (the page gives it a
 * new `key` with each render, which starts it again). A `timer` role is not
 * announced while it ticks; the screen's text says what to do. When it runs out the page is read
 * again, and the server shows "taking longer than usual", never "failed" (Design §10.5).
 */
export function Countdown({ secondsLeft, label, refreshAtEnd, className }: { secondsLeft: number; label: string; refreshAtEnd: boolean; className?: string }) {
  const router = useRouter();
  const [left, setLeft] = useState(secondsLeft);
  useEffect(() => {
    const started = Date.now();
    const timer = window.setInterval(() => {
      const next = Math.max(0, secondsLeft - Math.floor((Date.now() - started) / 1000));
      setLeft(next);
      if (next === 0) {
        window.clearInterval(timer);
        if (refreshAtEnd) router.refresh();
      }
    }, 1000);
    return () => window.clearInterval(timer);
  }, [refreshAtEnd, router, secondsLeft]);
  return (
    <span role="timer" aria-label={label} className={className}>
      {mmss(left)}
    </span>
  );
}
