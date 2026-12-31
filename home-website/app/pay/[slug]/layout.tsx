import "@home-service/design-tokens/tokens.css";
import "../../globals.css";

import { createTranslator, isLocale, locales } from "@home-service/i18n/website";
import type { Metadata } from "next";

import { figtree, menbereEthiopic, menbereLatin } from "@/app/fonts";
import { DEFAULT_LOCALE } from "@/lib/i18n/locale";

/*
 * The payment-link checkout's own root layout (P1.D3): `/pay/<locale>/…`, outside the website's
 * shell. Lightweight on purpose: no header client components (no market chip, account slot or
 * language switch script), the website's own fonts and styles only, nothing from another site.
 *
 * `instant = false`: these pages read the link's cookie and the API before they answer and have no
 * <Suspense> boundary, so the server sends the complete page at once. It works without JavaScript
 * (streamed content needs a script to appear), and a slow phone gets one response to render. The
 * flag turns off the static-shell check for this tree only (Next.js 16, route segment config
 * `instant`); the rest of the website keeps it.
 */
export const instant = false;

/**
 * `slug` is the root parameter of this tree: a language for the pages (`/pay/en/checkout`), the
 * token for the link itself (route.ts, rendered per request). Cache Components needs at least one
 * value; other slugs stay allowed.
 */
export function generateStaticParams() {
  return locales.map((slug) => ({ slug }));
}

export async function generateMetadata({ params }: LayoutProps<"/pay/[slug]">): Promise<Metadata> {
  const { slug } = await params;
  const locale = isLocale(slug) ? slug : DEFAULT_LOCALE;
  const t = createTranslator(locale, "websitePaymentLink");
  const shell = createTranslator(locale, "websiteShell");
  return { title: `${t("meta.title")} · ${shell("brand.name")}`, robots: { index: false, follow: false }, referrer: "same-origin" };
}

export default async function PaymentLinkLayout({ children, params }: LayoutProps<"/pay/[slug]">) {
  const { slug } = await params;
  const locale = isLocale(slug) ? slug : DEFAULT_LOCALE;
  return (
    <html lang={locale} className={`${figtree.variable} ${menbereEthiopic.variable} ${menbereLatin.variable}`}>
      <body>{children}</body>
    </html>
  );
}
