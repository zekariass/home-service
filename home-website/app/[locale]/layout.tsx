import "@home-service/design-tokens/tokens.css";
import "../globals.css";

import { createTranslator, isLocale, locales } from "@home-service/i18n/website";
import type { Metadata } from "next";
import { notFound } from "next/navigation";
import { Suspense } from "react";

import { LanguageLinks, LanguageSwitch } from "@/features/shell/LanguageSwitch";
import { MarketChipPlaceholder } from "@/features/shell/MarketChip";
import { AccountSlot, MarketSlot } from "@/features/shell/ShellSlots";
import { AccountLinkPlaceholder, SiteFooter, SiteHeader, SkipLink } from "@/features/shell/SiteHeader";

import { figtree, menbereEthiopic, menbereLatin } from "../fonts";

// The language is the first path segment (lib/i18n/locale.ts); the proxy redirects every other path.
export function generateStaticParams() {
  return locales.map((locale) => ({ locale }));
}

export async function generateMetadata({ params }: LayoutProps<"/[locale]">): Promise<Metadata> {
  const { locale } = await params;
  if (!isLocale(locale)) return {};
  const t = createTranslator(locale, "websiteShell");
  return {
    title: { default: t("brand.name"), template: `%s · ${t("brand.name")}` },
    description: t("metadata.description"),
    alternates: { languages: Object.fromEntries(locales.map((candidate) => [candidate, `/${candidate}`])) },
  };
}

export default async function RootLayout({ children, params }: LayoutProps<"/[locale]">) {
  const { locale } = await params;
  if (!isLocale(locale)) notFound();
  return (
    <html lang={locale} className={`${figtree.variable} ${menbereEthiopic.variable} ${menbereLatin.variable}`}>
      <body>
        <SkipLink locale={locale} />
        <SiteHeader
          locale={locale}
          market={
            <Suspense fallback={<MarketChipPlaceholder />}>
              <MarketSlot locale={locale} />
            </Suspense>
          }
          languageSwitch={
            <Suspense fallback={<LanguageLinks locale={locale} pathname={null} />}>
              <LanguageSwitch locale={locale} />
            </Suspense>
          }
          account={
            <Suspense fallback={<AccountLinkPlaceholder />}>
              <AccountSlot locale={locale} />
            </Suspense>
          }
        />
        <main id="main-content" tabIndex={-1}>
          {children}
        </main>
        <SiteFooter locale={locale} />
      </body>
    </html>
  );
}
