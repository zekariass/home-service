import { createTranslator, isLocale, type Locale } from "@home-service/i18n";
import type { Metadata } from "next";
import { notFound, redirect } from "next/navigation";
import { Suspense } from "react";

import { LoadingState } from "@/features/shell/States";
import { returnPath } from "@/features/sign-in/outcome";
import { PhoneForm } from "@/features/sign-in/PhoneForm";
import { SignInCard, SignInNotConfigured } from "@/features/sign-in/SignInViews";
import { callingCodeOf } from "@/lib/market/market";
import { getMarketContext } from "@/lib/market/server";
import { apiConnection, getSession, sessionsConfigured } from "@/lib/session/server";

export async function generateMetadata({ params }: PageProps<"/[locale]/sign-in">): Promise<Metadata> {
  const { locale } = await params;
  if (!isLocale(locale)) return {};
  return { title: createTranslator(locale, "websiteSignIn")("metadata.title"), robots: { index: false } };
}

export default async function SignInPage({ params, searchParams }: PageProps<"/[locale]/sign-in">) {
  const { locale } = await params;
  if (!isLocale(locale)) notFound();
  return (
    <Suspense fallback={<LoadingState locale={locale} rows={2} />}>
      <PhoneStep locale={locale} searchParams={searchParams} />
    </Suspense>
  );
}

// OPEN-QUESTION (P1.W1, legal documents): whether sign-up must show and record acceptance of the
// terms and privacy notice (markets.yaml LegalDocument), and in which words, is a legal decision;
// the page shows none until it is settled (Follow-ups: legal document pages).
async function PhoneStep({ locale, searchParams }: { locale: Locale; searchParams: Promise<Record<string, string | string[] | undefined>> }) {
  const query = await searchParams;
  const next = returnPath(query.next, locale);
  if ((await getSession()) !== null) redirect(next);
  const { code: market } = await getMarketContext();
  if (market === null || apiConnection() === null || !(await sessionsConfigured())) return <SignInNotConfigured locale={locale} />;
  const t = createTranslator(locale, "websiteSignIn");
  return (
    <SignInCard title={t("phone.title")} lead={t("phone.lead")}>
      <PhoneForm locale={locale} next={next} callingCode={callingCodeOf(market)} expired={query.expired === "1"} />
    </SignInCard>
  );
}
