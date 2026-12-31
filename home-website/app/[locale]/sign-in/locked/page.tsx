import { createTranslator, isLocale, type Locale } from "@home-service/i18n/website";
import type { Metadata } from "next";
import { notFound } from "next/navigation";

import { LockedView } from "@/features/sign-in/SignInViews";

export async function generateMetadata({ params }: PageProps<"/[locale]/sign-in/locked">): Promise<Metadata> {
  const { locale } = await params;
  if (!isLocale(locale)) return {};
  return { title: createTranslator(locale, "websiteSignIn")("locked.title"), robots: { index: false } };
}

export default async function LockedPage({ params, searchParams }: PageProps<"/[locale]/sign-in/locked">) {
  const { locale } = await params;
  if (!isLocale(locale)) notFound();
  return <Locked locale={locale} searchParams={searchParams} />;
}

async function Locked({ locale, searchParams }: { locale: Locale; searchParams: Promise<Record<string, string | string[] | undefined>> }) {
  const { minutes } = await searchParams;
  const value = typeof minutes === "string" && /^[0-9]{1,4}$/.test(minutes) ? Number(minutes) : null;
  return <LockedView locale={locale} minutes={value !== null && value > 0 ? value : null} />;
}
