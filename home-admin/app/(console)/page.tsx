import { createTranslator } from "@home-service/i18n/admin";
import { redirect } from "next/navigation";

import { EmptyState } from "@/components/states/States";
import { getLocale } from "@/lib/i18n/server";
import { getMarketContext } from "@/lib/market/server";
import { visibleNavigation } from "@/lib/navigation/access";
import { navigationRegistry } from "@/lib/navigation/registry";
import { permissionsInMarket, requireStaffSession } from "@/lib/session/session";

/** The console's start: the first page the staff member may open in the selected market. */
export default async function ConsoleHome() {
  const session = await requireStaffSession();
  const market = await getMarketContext();
  const selected = market.kind === "loaded" ? market.selected : null;
  const [first] = visibleNavigation(navigationRegistry, permissionsInMarket(session, selected));
  if (first !== undefined) redirect(first.href);
  const t = createTranslator(await getLocale(), "adminShell");
  return <EmptyState icon="globe-active" title={t("home.noAccessTitle")} body={t("home.noAccessBody")} />;
}
