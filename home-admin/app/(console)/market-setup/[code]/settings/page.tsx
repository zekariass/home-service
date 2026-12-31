import { loadSettings } from "@/features/market-setup/load";
import { SettingsView } from "@/features/market-setup/SettingsView";
import { Unconfigured } from "@/features/market-setup/ui";

import { marketSetupRequest, NOT_FOUND } from "../../_lib/request";

export default async function MarketSettingsPage({ params }: PageProps<"/market-setup/[code]/settings">) {
  const { code: path } = await params;
  const { locale, context, code } = await marketSetupRequest(path);
  if (context.kind !== "ready") return <Unconfigured locale={locale} />;
  const state = code === null ? NOT_FOUND : await loadSettings(context.api, code);
  return <SettingsView locale={locale} state={state} code={path} now={new Date()} />;
}
