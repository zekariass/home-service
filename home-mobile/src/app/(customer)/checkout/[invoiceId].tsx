// Paying one invoice (P1.M3; Figma "11 Checkout", Customer mobile; billing.yaml customer checkout
// operations). Opened from the invoice screen's "Pay", and later from an accepted offer (P1.M2,
// src/payments/links.ts). The flow is src/payments/checkout-flow.tsx; this screen gives it its app
// bar and starts a new one for every session, so nothing of a payment outlives the session.
import { useLocalSearchParams, useRouter } from 'expo-router';

import { useT } from '@/i18n/locale';
import { idParam } from '@/orders/orders-api';
import { CheckoutFlow } from '@/payments/checkout-flow';
import { usePaymentScope } from '@/payments/lifecycle';
import { OfflineNotice } from '@/shell/states';
import { BackAppBar, EmptyState, Skeleton } from '@/ui/components';
import { Screen } from '@/ui/screen';

export default function CheckoutScreen() {
  const t = useT('mobilePayments');
  const shell = useT('mobileShell');
  const router = useRouter();
  const params = useLocalSearchParams<{ invoiceId?: string }>();
  const invoiceId = idParam(params.invoiceId);
  const scope = usePaymentScope();
  const appBar = <BackAppBar title={t('title')} backLabel={shell('actions.back')} onBack={() => router.back()} />;

  if (invoiceId === undefined) {
    return (
      <Screen appBar={appBar}>
        <EmptyState icon="card" title={t('errors.notFound')} body={t('notFoundBody')} />
      </Screen>
    );
  }
  return (
    <Screen appBar={appBar}>
      <OfflineNotice />
      {scope === null ? <Skeleton height={240} /> : <CheckoutFlow key={scope} invoiceId={invoiceId} />}
    </Screen>
  );
}
