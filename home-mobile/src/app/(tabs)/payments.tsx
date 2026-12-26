// Payments tab (Figma "Payments / Invoices", 32:3852): the customer's invoices, and the receipts
// of their payments. Signed out: what signing in shows. A session without a customer account
// (the development placeholder) has none: the empty state. Paying an invoice is P1.M3's.
import { useState } from 'react';

import { useT } from '@/i18n/locale';
import { SegmentedTabs } from '@/orders/components';
import { InvoicesList, ReceiptsList } from '@/orders/lists';
import { useSession } from '@/session/session-context';
import { CenteredEmpty, OfflineNotice, SignedOutState } from '@/shell/states';
import { RootAppBar } from '@/ui/components';
import { Screen } from '@/ui/screen';

type PaymentsView = 'invoices' | 'receipts';

export default function PaymentsTab() {
  const t = useT('mobileShell');
  const orders = useT('mobileOrders');
  const { session } = useSession();
  const [view, setView] = useState<PaymentsView>('invoices');
  return (
    <Screen appBar={<RootAppBar title={t('tabs.payments')} />}>
      <OfflineNotice />
      {session === null ? (
        <SignedOutState icon="card" bodyKey="signedOut.payments" />
      ) : session.kind !== 'customer' ? (
        <CenteredEmpty icon="card" titleKey="payments.empty.title" bodyKey="payments.empty.body" />
      ) : (
        <>
          <SegmentedTabs
            tabs={[
              { key: 'invoices', label: orders('tabs.invoices') },
              { key: 'receipts', label: orders('tabs.receipts') },
            ]}
            selected={view}
            onSelect={setView}
          />
          {view === 'invoices' ? <InvoicesList /> : <ReceiptsList />}
        </>
      )}
    </Screen>
  );
}
