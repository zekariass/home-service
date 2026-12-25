// Payments tab. Signed out: what signing in shows. Signed in: its empty state until the feature
// task fills it (States page, "Empty · no bookings yet").

import { useT } from '@/i18n/locale';
import { useSession } from '@/session/session-context';
import { CenteredEmpty, OfflineNotice, SignedOutState } from '@/shell/states';
import { RootAppBar } from '@/ui/components';
import { Screen } from '@/ui/screen';

export default function PaymentsTab() {
  const t = useT('mobileShell');
  const { session } = useSession();

  return (
    <Screen appBar={<RootAppBar title={t('tabs.payments')} />}>
      <OfflineNotice />
      {session === null ? (
        <SignedOutState icon="card" bodyKey="signedOut.payments" />
      ) : (
        <CenteredEmpty
          icon="card"
          titleKey="payments.empty.title"
          bodyKey="payments.empty.body"

        />
      )}
    </Screen>
  );
}
