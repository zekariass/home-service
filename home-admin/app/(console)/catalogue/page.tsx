import { loadServices } from "@/features/catalogue/load";
import { ContextProblem, ServicesView } from "@/features/catalogue/ServicesView";
import { createTranslator } from "@home-service/i18n/admin";

import { catalogueRequest } from "./_lib/request";

export default async function CataloguePage() {
  const { locale, context } = await catalogueRequest();
  if (context.kind !== "ready") return <ContextProblem locale={locale} kind={context.kind} title={createTranslator(locale, "adminCatalogue")("navigation.label")} />;
  const state = await loadServices(context.api);
  return <ServicesView locale={locale} marketName={context.market.name} state={state} />;
}
