import { createTranslator, isLocale, type Locale } from "@home-service/i18n";
import type { Metadata } from "next";
import { io } from "next/cache";
import { notFound, redirect } from "next/navigation";
import { Suspense } from "react";

import { LoadingState } from "@/features/shell/States";
import { CodeForm } from "@/features/sign-in/CodeForm";
import { secondsUntil } from "@/features/sign-in/outcome";
import { SignInCard } from "@/features/sign-in/SignInViews";
import { formatPhoneNumber } from "@/lib/market/market";
import { getSession, getSignInState } from "@/lib/session/server";

export async function generateMetadata({ params }: PageProps<"/[locale]/sign-in/code">): Promise<Metadata> {
  const { locale } = await params;
  if (!isLocale(locale)) return {};
  return { title: createTranslator(locale, "websiteSignIn")("metadata.title"), robots: { index: false } };
}

export default async function SignInCodePage({ params, searchParams }: PageProps<"/[locale]/sign-in/code">) {
  const { locale } = await params;
  if (!isLocale(locale)) notFound();
  return (
    <Suspense fallback={<LoadingState locale={locale} rows={2} />}>
      <CodeStep locale={locale} searchParams={searchParams} />
    </Suspense>
  );
}

async function CodeStep({ locale, searchParams }: { locale: Locale; searchParams: Promise<Record<string, string | string[] | undefined>> }) {
  const query = await searchParams;
  if ((await getSession()) !== null) redirect(`/${locale}/account`);
  const state = await getSignInState();
  if (state === null) redirect(`/${locale}/sign-in?expired=1`);
  const t = createTranslator(locale, "websiteSignIn");
  await io();
  const resendInSeconds = secondsUntil(state.resendAvailableAt);
  return (
    <SignInCard
      title={t("code.title", { length: state.codeLength })}
      lead={t("code.lead", { phone: formatPhoneNumber(state.phoneNumber, state.market) })}
    >
      <CodeForm locale={locale} codeLength={state.codeLength} resendInSeconds={resendInSeconds} resent={query.resent === "1"} />
    </SignInCard>
  );
}
