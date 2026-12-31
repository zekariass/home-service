import { loadTranslations } from "@/features/market-setup/load";
import { TranslationsView } from "@/features/market-setup/TranslationsView";
import { Unconfigured } from "@/features/market-setup/ui";

import { marketSetupRequest, NOT_FOUND } from "../../_lib/request";

export default async function MarketTranslationsPage({ params }: PageProps<"/market-setup/[code]/translations">) {
  const { code: path } = await params;
  const { locale, context, code } = await marketSetupRequest(path);
  if (context.kind !== "ready") return <Unconfigured locale={locale} />;
  const state = code === null ? NOT_FOUND : await loadTranslations(context.api, code);
  return <TranslationsView locale={locale} state={state} code={path} />;
}
