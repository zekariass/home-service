// Support tab. Signed out: what signing in shows. Signed in: its empty state until the feature
// task fills it (States page, "Empty · no bookings yet").

import { useT } from '@/i18n/locale';
import { useSession } from '@/session/session-context';
import { CenteredEmpty, OfflineNotice, SignedOutState } from '@/shell/states';
import { RootAppBar } from '@/ui/components';
import { Screen } from '@/ui/screen';

export default function SupportTab() {
  const t = useT('mobileShell');
  const { session } = useSession();

  return (
    <Screen appBar={<RootAppBar title={t('tabs.support')} />}>
      <OfflineNotice />
      {session === null ? (
        <SignedOutState icon="chat" bodyKey="signedOut.support" />
      ) : (
        <CenteredEmpty
          icon="chat"
          titleKey="support.empty.title"
          bodyKey="support.empty.body"

        />
      )}
    </Screen>
  );
}
