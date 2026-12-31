import "@home-service/design-tokens/tokens.css";
import "./globals.css";

import { createTranslator } from "@home-service/i18n/admin";
import type { Metadata } from "next";

import { getLocale } from "@/lib/i18n/server";

import { figtree, menbere } from "./fonts";

export async function generateMetadata(): Promise<Metadata> {
  const t = createTranslator(await getLocale(), "adminShell");
  return {
    title: `${t("app.title")} · ${t("app.name")}`,
    // Staff-only: keep the console out of search engines.
    robots: { index: false, follow: false },
  };
}

export default async function RootLayout({ children }: LayoutProps<"/">) {
  const locale = await getLocale();
  return (
    <html lang={locale} className={`${figtree.variable} ${menbere.variable}`}>
      <body>{children}</body>
    </html>
  );
}
