// The five tabs of the provider app (Figma Handoff, "Navigation map"): Jobs, Schedule,
// Earnings, Training, Profile. Onboarding and SOS sit outside the tabs.
import { Tabs } from 'expo-router/js-tabs';

import { useT } from '@/i18n/locale';
import { BottomNavigation } from '@/ui/bottom-navigation';

export default function TabsLayout() {
  const t = useT('providerShell');
  return (
    <Tabs screenOptions={{ headerShown: false }} tabBar={(props) => <BottomNavigation {...props} />}>
      <Tabs.Screen name="index" options={{ title: t('tabs.jobs'), tabBarButtonTestID: 'tab-jobs' }} />
      <Tabs.Screen name="schedule" options={{ title: t('tabs.schedule'), tabBarButtonTestID: 'tab-schedule' }} />
      <Tabs.Screen name="earnings" options={{ title: t('tabs.earnings'), tabBarButtonTestID: 'tab-earnings' }} />
      <Tabs.Screen name="training" options={{ title: t('tabs.training'), tabBarButtonTestID: 'tab-training' }} />
      <Tabs.Screen name="profile" options={{ title: t('tabs.profile'), tabBarButtonTestID: 'tab-profile' }} />
    </Tabs>
  );
}
