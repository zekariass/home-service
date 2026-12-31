import { createTranslator } from "@home-service/i18n/admin";

import { PageHeader } from "@/components/states/States";
import { FormVersionView } from "@/features/catalogue/FormVersionView";
import { loadFormVersion } from "@/features/catalogue/load";
import { ContextProblem, LoadFailure } from "@/features/catalogue/ServicesView";

import { discardFormDraftAction, publishFormVersionAction, saveFormDraftAction } from "../../../actions";
import { catalogueRequest, FORBIDDEN } from "../../../_lib/request";

export default async function NewFormPage({ params }: PageProps<"/catalogue/[serviceCode]/form/new">) {
  const { serviceCode } = await params;
  const { locale, context } = await catalogueRequest();
  const t = createTranslator(locale, "adminCatalogue");
  if (context.kind !== "ready") return <ContextProblem locale={locale} kind={context.kind} title={t("navigation.label")} />;
  if (!context.abilities.manageForms) {
    return <LoadFailure locale={locale} failure={FORBIDDEN} retryHref={`/catalogue/${serviceCode}`} header={<PageHeader title={t("form.titleUnknown")} />} />;
  }
  const state = await loadFormVersion(context.api, serviceCode, null);
  return (
    <FormVersionView
      locale={locale}
      state={state}
      abilities={context.abilities}
      timeZone={context.market.timeZone}
      marketCode={context.market.code}
      now={new Date()}
      actions={{ save: saveFormDraftAction, publish: publishFormVersionAction, discard: discardFormDraftAction }}
      serviceCode={serviceCode}
      isNew
    />
  );
}
