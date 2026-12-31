import { createTranslator } from "@home-service/i18n/admin";
import { redirect } from "next/navigation";

import { Icon } from "@/components/Icon";
import { LanguageSwitch } from "@/components/shell/LanguageSwitch";
import { getLocale } from "@/lib/i18n/server";
import { permissionsUsedBy } from "@/lib/navigation/access";
import { navigationRegistry } from "@/lib/navigation/registry";
import { getStaffSession, isDevelopmentSignInAllowed } from "@/lib/session/session";

import { DevelopmentSignInForm } from "./DevelopmentSignInForm";
import styles from "./sign-in.module.css";

/**
 * Sign-in placeholder. Staff sign-in waits for open decision D5 (identity provider with MFA), so the
 * page only says so, except where the development placeholder is allowed (`next dev` with
 * HOME_ADMIN_DEVELOPMENT_SIGN_IN=enabled, on localhost), which adds its form.
 */
export default async function SignInPage() {
  if ((await getStaffSession()) !== null) redirect("/");
  const locale = await getLocale();
  const t = createTranslator(locale, "adminShell");
  const development = await isDevelopmentSignInAllowed();
  return (
    <div className={styles.page}>
      <div className={styles.language}>
        <LanguageSwitch locale={locale} />
      </div>
      <main className={styles.card}>
        <div className={styles.brand}>
          <p className={`text-title-s ${styles.product}`}>{t("app.name")}</p>
          <p className={`text-label-s ${styles.secondary}`}>{t("app.title")}</p>
        </div>
        <h1 className="text-title-l">{t("signIn.title")}</h1>
        <div className={styles.banner}>
          <Icon name="info" size="md" />
          <div className={styles.bannerText}>
            <p className="text-label-m">{t("signIn.unavailableTitle")}</p>
            <p className={`text-body-s ${styles.secondary}`}>{t("signIn.unavailableBody")}</p>
          </div>
        </div>
        {development ? (
          <DevelopmentSignInForm
            menuPermissions={permissionsUsedBy(navigationRegistry)}
            labels={{
              title: t("signIn.devTitle"),
              body: t("signIn.devBody"),
              displayName: t("signIn.displayName"),
              permissions: t("signIn.permissions"),
              permissionsHint: t("signIn.permissionsHint"),
              menuPermissions: t("signIn.registryPermissions"),
              noMenuPermissions: t("signIn.noRegistryPermissions"),
              submit: t("signIn.submit"),
              invalidName: t("signIn.invalidName"),
              invalidPermission: t("signIn.invalidPermission", { code: "{code}" }),
            }}
          />
        ) : null}
      </main>
    </div>
  );
}
