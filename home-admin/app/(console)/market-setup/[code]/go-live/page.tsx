import { GoLiveView } from "@/features/market-setup/GoLiveView";
import { loadGoLive } from "@/features/market-setup/load";
import { Unconfigured } from "@/features/market-setup/ui";

import { decideGoLiveRequestAction, requestGoLiveAction, withdrawGoLiveRequestAction } from "../../actions";
import { marketSetupRequest, NOT_FOUND } from "../../_lib/request";

export default async function MarketGoLivePage({ params }: PageProps<"/market-setup/[code]/go-live">) {
  const { code: path } = await params;
  const { locale, context, code } = await marketSetupRequest(path);
  if (context.kind !== "ready") return <Unconfigured locale={locale} />;
  // The Market Pack is evaluated for this render: its fingerprint is what the owner reviews here
  // and what an approval from this page sends back.
  const state = code === null ? NOT_FOUND : await loadGoLive(context.api, code);
  return (
    <GoLiveView
      locale={locale}
      state={state}
      abilities={context.abilities}
      viewer={context.viewer}
      actions={{ request: requestGoLiveAction, withdraw: withdrawGoLiveRequestAction, decide: decideGoLiveRequestAction }}
      code={path}
    />
  );
}
