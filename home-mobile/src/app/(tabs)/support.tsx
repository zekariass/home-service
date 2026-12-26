// Support tab (Figma "Support / Home", 33:3875), with only what is settled: how to get help with
// a booking (open it, give its reference), the safety rule for the visit, and the customer's
// orders to open. The design's call, chat and "report a problem" need operations no contract
// has yet, and the call-centre number is not decided:
// OPEN-QUESTION, P1.M1 (https://github.com/zekariass/home-service/pull/71): the call-centre
// number, Design §6.8. No number or hours are configured for the market. Placeholder: the tab says
// phone and chat support are not in the app yet, and shows no number.
import { color } from '@home-service/design-tokens';

import { useT } from '@/i18n/locale';
import { OrdersList } from '@/orders/lists';
import { useSession } from '@/session/session-context';
import { CenteredEmpty, OfflineNotice, SignedOutState } from '@/shell/states';
import { AppText } from '@/ui/app-text';
import { Banner, Card, RootAppBar, SectionHeader } from '@/ui/components';
import { Screen } from '@/ui/screen';

export default function SupportTab() {
  const t = useT('mobileShell');
  const orders = useT('mobileOrders');
  const { session } = useSession();
  return (
    <Screen appBar={<RootAppBar title={t('tabs.support')} />}>
      <OfflineNotice />
      {session === null ? (
        <SignedOutState icon="chat" bodyKey="signedOut.support" />
      ) : session.kind !== 'customer' ? (
        <CenteredEmpty icon="chat" titleKey="support.empty.title" bodyKey="support.empty.body" />
      ) : (
        <>
          <Card>
            <AppText variant="titleS" accessibilityRole="header">
              {orders('support.heading')}
            </AppText>
            <AppText variant="bodyM" color={color.text.secondary}>
              {orders('support.body')}
            </AppText>
            <AppText variant="bodyS" color={color.text.secondary} testID="support-channels">
              {orders('support.channelsPending')}
            </AppText>
          </Card>
          <Banner tone="info" icon="shieldCheck" title={orders('support.safety')} />
          <SectionHeader title={orders('support.bookings')} />
          <OrdersList emptyBody={orders('support.bookingsEmpty')} testID="support-orders" />
        </>
      )}
    </Screen>
  );
}
