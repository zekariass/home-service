import { createTranslator } from "@home-service/i18n/admin";

import { PageHeader } from "@/components/states/States";
import { loadPriceBookVersion } from "@/features/catalogue/load";
import { ReviewView } from "@/features/catalogue/ReviewView";
import { ContextProblem, LoadFailure } from "@/features/catalogue/ServicesView";

import { decidePriceBookVersionAction } from "../../../../actions";
import { catalogueRequest, FORBIDDEN } from "../../../../_lib/request";

export default async function ReviewPage({ params }: PageProps<"/catalogue/[serviceCode]/price-book/[versionId]/review">) {
  const { serviceCode, versionId } = await params;
  const { locale, context } = await catalogueRequest();
  const t = createTranslator(locale, "adminCatalogue");
  if (context.kind !== "ready") return <ContextProblem locale={locale} kind={context.kind} title={t("navigation.label")} />;
  if (!context.abilities.viewPriceBooks) {
    return <LoadFailure locale={locale} failure={FORBIDDEN} retryHref={`/catalogue/${serviceCode}`} header={<PageHeader title={t("review.titleUnknown")} />} />;
  }
  const state = await loadPriceBookVersion(context.api, serviceCode, versionId, true);
  return (
    <ReviewView
      locale={locale}
      state={state}
      viewer={context.viewer}
      timeZone={context.market.timeZone}
      marketCode={context.market.code}
      now={new Date()}
      decide={decidePriceBookVersionAction}
      serviceCode={serviceCode}
      versionId={versionId}
    />
  );
}
