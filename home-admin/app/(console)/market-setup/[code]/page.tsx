import { loadMarketPack } from "@/features/market-setup/load";
import { MarketPackView } from "@/features/market-setup/MarketPackView";
import { Unconfigured } from "@/features/market-setup/ui";

import { recordEvidenceAction, withdrawEvidenceAction } from "../actions";
import { marketSetupRequest, NOT_FOUND } from "../_lib/request";

export default async function MarketPackPage({ params }: PageProps<"/market-setup/[code]">) {
  const { code: path } = await params;
  const { locale, context, code } = await marketSetupRequest(path);
  if (context.kind !== "ready") return <Unconfigured locale={locale} />;
  const state = code === null ? NOT_FOUND : await loadMarketPack(context.api, code);
  return <MarketPackView locale={locale} state={state} abilities={context.abilities} actions={{ record: recordEvidenceAction, withdraw: withdrawEvidenceAction }} code={path} />;
}
