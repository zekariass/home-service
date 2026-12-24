// Bookings tab. Signed out: what signing in shows. Signed in: its empty state until the feature
// task fills it (States page, "Empty · no bookings yet").
import { useRouter } from 'expo-router';

import { useT } from '@/i18n/locale';
import { useSession } from '@/session/session-context';
import { CenteredEmpty, OfflineNotice, SignedOutState } from '@/shell/states';
import { Button, RootAppBar } from '@/ui/components';
import { Screen } from '@/ui/screen';

export default function BookingsTab() {
  const t = useT('mobileShell');
  const { session } = useSession();
  const router = useRouter();
  return (
    <Screen appBar={<RootAppBar title={t('tabs.bookings')} />}>
      <OfflineNotice />
      {session === null ? (
        <SignedOutState icon="calendar" bodyKey="signedOut.bookings" />
      ) : (
        <CenteredEmpty
          icon="calendarLarge"
          titleKey="bookings.empty.title"
          bodyKey="bookings.empty.body"
          action={<Button label={t('actions.bookService')} onPress={() => router.navigate('/')} testID="book-service" />}
        />
      )}
    </Screen>
  );
}
