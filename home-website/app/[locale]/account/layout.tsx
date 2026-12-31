import { isLocale } from "@home-service/i18n/website";
import { notFound } from "next/navigation";

import { AccountNav } from "@/features/account/AccountNav";
import styles from "@/features/account/Account.module.css";

/*
 * The account area's frame: the side navigation and the page.
 *
 * `instant = false`: the account's pages read the session and the API before they answer and have
 * no <Suspense> boundary, so the server sends the complete page at once, as the payment-link pages
 * do (app/pay/[slug]/layout.tsx). Content streamed inside <Suspense> stays hidden until a script
 * shows it: without JavaScript a customer saw only the loading state, so the pay form, the waiting
 * screen and the settings forms never appeared, and a slow phone showed nothing until it had run
 * the scripts. The flag turns off the static-shell check for this tree only (Next.js 16, route
 * segment config `instant`). Nothing here is prerendered with data: each page reads the session at
 * request time and is sent with no-store (scripts/check-prerendered-routes.mjs and
 * scripts/smoke-production.mjs check both).
 */
export const instant = false;

export default async function AccountLayout({ children, params }: LayoutProps<"/[locale]/account">) {
  const { locale } = await params;
  if (!isLocale(locale)) notFound();
  return (
    <div className={`page-width ${styles.layout}`}>
      <AccountNav locale={locale} />
      <div className={styles.content}>{children}</div>
    </div>
  );
}
