import { createTranslator } from "@home-service/i18n/admin";

import { FormVersionView } from "@/features/catalogue/FormVersionView";
import { loadFormVersion } from "@/features/catalogue/load";
import { ContextProblem } from "@/features/catalogue/ServicesView";

import { discardFormDraftAction, publishFormVersionAction, saveFormDraftAction } from "../../../actions";
import { catalogueRequest } from "../../../_lib/request";

export default async function FormVersionPage({ params }: PageProps<"/catalogue/[serviceCode]/form/[versionId]">) {
  const { serviceCode, versionId } = await params;
  const { locale, context } = await catalogueRequest();
  if (context.kind !== "ready") return <ContextProblem locale={locale} kind={context.kind} title={createTranslator(locale, "adminCatalogue")("navigation.label")} />;
  const state = await loadFormVersion(context.api, serviceCode, versionId);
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
      isNew={false}
    />
  );
}
