import { loadZones } from "@/features/market-setup/load";
import { Unconfigured } from "@/features/market-setup/ui";
import { ZonesView } from "@/features/market-setup/ZonesView";

import { saveCityAction, saveSubCityAction, saveZoneAction } from "../../actions";
import { marketSetupRequest, NOT_FOUND } from "../../_lib/request";

export default async function MarketZonesPage({ params }: PageProps<"/market-setup/[code]/zones">) {
  const { code: path } = await params;
  const { locale, context, code } = await marketSetupRequest(path);
  if (context.kind !== "ready") return <Unconfigured locale={locale} />;
  const state = code === null ? NOT_FOUND : await loadZones(context.api, code);
  return <ZonesView locale={locale} state={state} abilities={context.abilities} actions={{ city: saveCityAction, subCity: saveSubCityAction, zone: saveZoneAction }} code={path} />;
}
