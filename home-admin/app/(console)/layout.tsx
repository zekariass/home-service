import { createTranslator } from "@home-service/i18n/admin";

import { ConsoleShell } from "@/components/shell/ConsoleShell";
import { getLocale } from "@/lib/i18n/server";
import { getMarketContext } from "@/lib/market/server";
import { visibleNavigation } from "@/lib/navigation/access";
import { navigationRegistry } from "@/lib/navigation/registry";
import { permissionsInMarket, requireStaffSession } from "@/lib/session/session";

/** Every console page: signed in, inside the shell. Each page checks its own access as well. */
export default async function ConsoleLayout({ children }: LayoutProps<"/">) {
  const session = await requireStaffSession();
  const [locale, market] = await Promise.all([getLocale(), getMarketContext()]);
  const selected = market.kind === "loaded" ? market.selected : null;
  const t = createTranslator(locale, "adminShell");
  return (
    <ConsoleShell
      locale={locale}
      displayName={session.displayName}
      roleLabel={t("session.developmentRole")}
      entries={visibleNavigation(navigationRegistry, permissionsInMarket(session, selected))}
      market={market}
    >
      {children}
    </ConsoleShell>
  );
}
