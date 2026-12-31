import { SECTION_CODE, UUID } from "@/features/market-setup/api";
import { loadVersion } from "@/features/market-setup/load";
import { VersionView } from "@/features/market-setup/SettingsView";
import { Unconfigured } from "@/features/market-setup/ui";

import {
  cancelSettingsVersionAction,
  decideSettingsVersionAction,
  discardSettingsDraftAction,
  publishSettingsVersionAction,
  saveSettingsDraftAction,
  submitSettingsVersionAction,
} from "../../../../actions";
import { marketSetupRequest, NOT_FOUND } from "../../../../_lib/request";

export default async function MarketSettingsVersionPage({ params }: PageProps<"/market-setup/[code]/settings/[section]/[versionId]">) {
  const { code: path, section, versionId } = await params;
  const { locale, context, code } = await marketSetupRequest(path);
  if (context.kind !== "ready") return <Unconfigured locale={locale} />;
  const state = code === null || !SECTION_CODE.test(section) || !UUID.test(versionId) ? NOT_FOUND : await loadVersion(context.api, code, section, versionId);
  return (
    <VersionView
      locale={locale}
      state={state}
      abilities={context.abilities}
      viewer={context.viewer}
      actions={{
        save: saveSettingsDraftAction,
        publish: publishSettingsVersionAction,
        submit: submitSettingsVersionAction,
        decide: decideSettingsVersionAction,
        discard: discardSettingsDraftAction,
        cancel: cancelSettingsVersionAction,
      }}
      code={path}
      sectionCode={section}
      now={new Date()}
    />
  );
}
