import { createTranslator } from "@home-service/i18n/admin";

import { loadService } from "@/features/catalogue/load";
import { ContextProblem } from "@/features/catalogue/ServicesView";
import { ServiceView } from "@/features/catalogue/ServiceView";

import { catalogueRequest } from "../_lib/request";

export default async function ServicePage({ params }: PageProps<"/catalogue/[serviceCode]">) {
  const { serviceCode } = await params;
  const { locale, context } = await catalogueRequest();
  if (context.kind !== "ready") return <ContextProblem locale={locale} kind={context.kind} title={createTranslator(locale, "adminCatalogue")("navigation.label")} />;
  const state = await loadService(context.api, serviceCode, context.abilities.viewPriceBooks);
  return <ServiceView locale={locale} state={state} abilities={context.abilities} timeZone={context.market.timeZone} now={new Date()} serviceCode={serviceCode} />;
}
