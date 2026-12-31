"use client";

import { createTranslator, isLocale, type Locale } from "@home-service/i18n/admin";
import { useSyncExternalStore } from "react";

import { ErrorState } from "@/components/states/States";

/** The digest Next.js gives a server error; shown as the reference only if it looks like one. */
const DIGEST = /^[0-9A-Za-z-]{1,64}$/;

function subscribe(): () => void {
  return () => {};
}

/** The page's language, from <html lang>, which the root layout sets from the language cookie. */
function useDocumentLocale(): Locale {
  const lang = useSyncExternalStore(
    subscribe,
    () => document.documentElement.lang,
    () => "en",
  );
  return isLocale(lang) ? lang : "en";
}

/**
 * Error boundary of the console's pages: anything a page throws unexpectedly (for example an API
 * answer the client refuses) is shown as the States page's error state, in the page's language,
 * with a retry, instead of Next.js's default error page. `retry()` re-fetches and re-renders the
 * segment (Next.js 16: `reset()` only re-renders, which cannot recover from a server error). The
 * message is never shown: in production a server error's message is generic anyway, and the
 * digest (bounded, as the API's correlation ID is) is what matches the server logs.
 */
export default function ConsoleError({ error, retry }: { error: unknown; retry: () => void }) {
  const t = createTranslator(useDocumentLocale(), "adminShell");
  const candidate = error instanceof Error ? (error as Error & { digest?: unknown }).digest : undefined;
  const digest = typeof candidate === "string" && DIGEST.test(candidate) ? candidate : undefined;
  return (
    <ErrorState
      title={t("errors.unexpectedTitle")}
      body={t("errors.unexpectedBody")}
      retry={{ label: t("errors.retry"), onRetry: retry }}
      reference={digest === undefined ? undefined : t("errors.reference", { reference: digest })}
    />
  );
}
