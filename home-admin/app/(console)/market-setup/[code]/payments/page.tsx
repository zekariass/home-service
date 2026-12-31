import { loadPayments } from "@/features/market-setup/load";
import { PaymentsView } from "@/features/market-setup/PaymentsView";
import { Unconfigured } from "@/features/market-setup/ui";

import { marketSetupRequest, NOT_FOUND } from "../../_lib/request";

export default async function MarketPaymentsPage({ params }: PageProps<"/market-setup/[code]/payments">) {
  const { code: path } = await params;
  const { locale, context, code } = await marketSetupRequest(path);
  if (context.kind !== "ready") return <Unconfigured locale={locale} />;
  const state = code === null ? NOT_FOUND : await loadPayments(context.api, code);
  return <PaymentsView locale={locale} state={state} code={path} now={new Date()} />;
}
