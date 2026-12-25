import { isLocale } from "@home-service/i18n";
import { notFound } from "next/navigation";

import { Suspense } from "react";

import { AccountNav, AccountNavList } from "@/features/account/AccountNav";
import styles from "@/features/account/Account.module.css";

// The account area's frame: the side navigation and the page. Each page reads the session itself,
// inside <Suspense>, so this frame is prerendered.
export default async function AccountLayout({ children, params }: LayoutProps<"/[locale]/account">) {
  const { locale } = await params;
  if (!isLocale(locale)) notFound();
  return (
    <div className={`page-width ${styles.layout}`}>
      <Suspense fallback={<AccountNavList locale={locale} pathname={null} />}>
        <AccountNav locale={locale} />
      </Suspense>
      <div className={styles.content}>{children}</div>
    </div>
  );
}
