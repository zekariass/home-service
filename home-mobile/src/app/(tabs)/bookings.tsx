// Bookings tab (Figma "Bookings / Scheduled visits", 28:2332): upcoming and past visits, and the
// customer's orders and plans. Signed out: what signing in shows. A session without a customer
// account (the development placeholder) has no bookings: the empty state.
import { useRouter } from 'expo-router';
import { useState } from 'react';

import { useT } from '@/i18n/locale';
import { SegmentedTabs } from '@/orders/components';
import { OrdersList, VisitsList } from '@/orders/lists';
import { useSession } from '@/session/session-context';
import { CenteredEmpty, OfflineNotice, SignedOutState } from '@/shell/states';
import { Button, RootAppBar } from '@/ui/components';
import { Screen } from '@/ui/screen';

type BookingsView = 'upcoming' | 'past' | 'orders';

export default function BookingsTab() {
  const t = useT('mobileShell');
  const orders = useT('mobileOrders');
  const { session } = useSession();
  const router = useRouter();
  const [view, setView] = useState<BookingsView>('upcoming');
  const bookService = <Button label={t('actions.bookService')} onPress={() => router.navigate('/')} testID="book-service" />;
  return (
    <Screen appBar={<RootAppBar title={t('tabs.bookings')} />}>
      <OfflineNotice />
      {session === null ? (
        <SignedOutState icon="calendar" bodyKey="signedOut.bookings" />
      ) : session.kind !== 'customer' ? (
        <CenteredEmpty icon="calendarLarge" titleKey="bookings.empty.title" bodyKey="bookings.empty.body" action={bookService} />
      ) : (
        <>
          <SegmentedTabs
            tabs={[
              { key: 'upcoming', label: orders('tabs.upcoming') },
              { key: 'past', label: orders('tabs.past') },
              { key: 'orders', label: orders('tabs.orders') },
            ]}
            selected={view}
            onSelect={setView}
          />
          {view === 'upcoming' && <VisitsList key="upcoming" period="UPCOMING" emptyAction={bookService} />}
          {view === 'past' && <VisitsList key="past" period="PAST" />}
          {view === 'orders' && <OrdersList />}
        </>
      )}
    </Screen>
  );
}
