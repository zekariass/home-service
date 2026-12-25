// The five tabs of the customer app (Figma Handoff, "Navigation map"; Components, "Bottom
// navigation", app Customer): Home, Bookings, Payments, Support, Profile.
import { Tabs } from 'expo-router/js-tabs';

import { useT } from '@/i18n/locale';
import { BottomNavigation } from '@/ui/bottom-navigation';

export default function TabsLayout() {
  const t = useT('mobileShell');
  return (
    <Tabs screenOptions={{ headerShown: false }} tabBar={(props) => <BottomNavigation {...props} />}>
      <Tabs.Screen name="index" options={{ title: t('tabs.home'), tabBarButtonTestID: 'tab-home' }} />
      <Tabs.Screen name="bookings" options={{ title: t('tabs.bookings'), tabBarButtonTestID: 'tab-bookings' }} />
      <Tabs.Screen name="payments" options={{ title: t('tabs.payments'), tabBarButtonTestID: 'tab-payments' }} />
      <Tabs.Screen name="support" options={{ title: t('tabs.support'), tabBarButtonTestID: 'tab-support' }} />
      <Tabs.Screen name="profile" options={{ title: t('tabs.profile'), tabBarButtonTestID: 'tab-profile' }} />
    </Tabs>
  );
}
