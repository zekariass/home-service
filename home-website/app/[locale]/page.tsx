import { isLocale } from "@home-service/i18n/website";
import { notFound } from "next/navigation";

import { LandingView } from "@/features/landing/LandingView";

export default async function LandingPage({ params }: PageProps<"/[locale]">) {
  const { locale } = await params;
  if (!isLocale(locale)) notFound();
  return <LandingView locale={locale} />;
}
