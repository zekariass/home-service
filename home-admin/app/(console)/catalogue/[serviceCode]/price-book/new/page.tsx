import { createTranslator } from "@home-service/i18n/admin";

import { loadNewPriceBook } from "@/features/catalogue/load";
import { NewPriceBookView } from "@/features/catalogue/PriceBookVersionView";
import { ContextProblem, LoadFailure } from "@/features/catalogue/ServicesView";
import { PageHeader } from "@/components/states/States";

import { savePriceBookDraftAction } from "../../../actions";
import { catalogueRequest, FORBIDDEN } from "../../../_lib/request";

export default async function NewPriceBookPage({ params }: PageProps<"/catalogue/[serviceCode]/price-book/new">) {
  const { serviceCode } = await params;
  const { locale, context } = await catalogueRequest();
  const t = createTranslator(locale, "adminCatalogue");
  if (context.kind !== "ready") return <ContextProblem locale={locale} kind={context.kind} title={t("navigation.label")} />;
  if (!context.abilities.managePriceBooks) {
    return <LoadFailure locale={locale} failure={FORBIDDEN} retryHref={`/catalogue/${serviceCode}`} header={<PageHeader title={t("priceBook.titleUnknown")} />} />;
  }
  const state = await loadNewPriceBook(context.api, serviceCode);
  return (
    <NewPriceBookView
      locale={locale}
      state={state}
      currency={context.market.currency}
      marketCode={context.market.code}
      now={new Date()}
      actions={{ save: savePriceBookDraftAction }}
      serviceCode={serviceCode}
    />
  );
}
