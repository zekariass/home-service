import { createTranslator } from "@home-service/i18n/admin";

import { PageHeader } from "@/components/states/States";
import { loadPriceBookVersion } from "@/features/catalogue/load";
import { PriceBookVersionView } from "@/features/catalogue/PriceBookVersionView";
import { ContextProblem, LoadFailure } from "@/features/catalogue/ServicesView";

import {
  cancelPriceBookVersionAction,
  discardPriceBookDraftAction,
  savePriceBookDraftAction,
  submitPriceBookVersionAction,
  withdrawPriceBookVersionAction,
} from "../../../actions";
import { catalogueRequest, FORBIDDEN } from "../../../_lib/request";

export default async function PriceBookVersionPage({ params }: PageProps<"/catalogue/[serviceCode]/price-book/[versionId]">) {
  const { serviceCode, versionId } = await params;
  const { locale, context } = await catalogueRequest();
  const t = createTranslator(locale, "adminCatalogue");
  if (context.kind !== "ready") return <ContextProblem locale={locale} kind={context.kind} title={t("navigation.label")} />;
  if (!context.abilities.viewPriceBooks) {
    return <LoadFailure locale={locale} failure={FORBIDDEN} retryHref={`/catalogue/${serviceCode}`} header={<PageHeader title={t("priceBook.titleUnknown")} />} />;
  }
  // The test run changes nothing (pricing.yaml runAdminPriceTestCases), so the page makes one on
  // every render: for a draft as the maker edits it, and for a version awaiting approval.
  const state = await loadPriceBookVersion(context.api, serviceCode, versionId, true);
  return (
    <PriceBookVersionView
      locale={locale}
      state={state}
      abilities={context.abilities}
      viewer={context.viewer}
      market={context.market}
      now={new Date()}
      actions={{
        save: savePriceBookDraftAction,
        submit: submitPriceBookVersionAction,
        withdraw: withdrawPriceBookVersionAction,
        discard: discardPriceBookDraftAction,
        cancel: cancelPriceBookVersionAction,
      }}
      serviceCode={serviceCode}
    />
  );
}
