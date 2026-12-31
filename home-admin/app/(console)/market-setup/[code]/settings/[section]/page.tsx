import { SECTION_CODE } from "@/features/market-setup/api";
import { loadSection } from "@/features/market-setup/load";
import { SectionView } from "@/features/market-setup/SettingsView";
import { Unconfigured } from "@/features/market-setup/ui";

import { saveSettingsDraftAction } from "../../../actions";
import { marketSetupRequest, NOT_FOUND } from "../../../_lib/request";

export default async function MarketSettingsSectionPage({ params }: PageProps<"/market-setup/[code]/settings/[section]">) {
  const { code: path, section } = await params;
  const { locale, context, code } = await marketSetupRequest(path);
  if (context.kind !== "ready") return <Unconfigured locale={locale} />;
  const state = code === null || !SECTION_CODE.test(section) ? NOT_FOUND : await loadSection(context.api, code, section);
  return <SectionView locale={locale} state={state} abilities={context.abilities} save={saveSettingsDraftAction} code={path} sectionCode={section} now={new Date()} />;
}
