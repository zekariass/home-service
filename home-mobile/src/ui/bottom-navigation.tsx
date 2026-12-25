// Bottom navigation (Figma Components, "Bottom navigation", app Customer; Handoff, "Navigation
// map"): Home, Bookings, Payments, Support, Profile. Each item shows an icon and a label, so the
// active tab is never colour alone. The same component as the provider app's, with the
// customer's tabs.
import { color, radius, size, space } from '@home-service/design-tokens';
import type { BottomTabBarProps } from 'expo-router/js-tabs';
import { Pressable, View } from 'react-native';

import { AppText } from './app-text';
import { Icon, type IconName } from './icon';
import { componentSize } from './metrics';

/** The icon of each tab route, by route name. */
export const tabIcons: Readonly<Record<string, IconName>> = {
  index: 'home',
  bookings: 'calendar',
  payments: 'card',
  support: 'chat',
  profile: 'user',
};

export function BottomNavigation({ state, descriptors, emitter, navigateToTab, insets }: BottomTabBarProps) {
  return (
    <View
      accessibilityRole="tablist"
      style={{
        backgroundColor: color.bg.surface,
        borderTopWidth: 1,
        borderTopColor: color.border.default,
        paddingHorizontal: space[8],
        paddingBottom: insets.bottom,
      }}>
      <View style={{ height: componentSize.bottomNavigationHeight, flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between' }}>
        {state.routes.map((route, index) => {
          const focused = index === state.index;
          const { options } = descriptors[route.key];
          const label = options.title ?? route.name;
          const tint = focused ? color.icon.brand : color.icon.secondary;
          const onPress = () => {
            const event = emitter.emit({ type: 'tabPress', target: route.key, canPreventDefault: true });
            if (!focused && !event.defaultPrevented) {
              navigateToTab(route.key);
            }
          };
          return (
            <Pressable
              key={route.key}
              accessibilityRole="tab"
              accessibilityState={{ selected: focused }}
              accessibilityLabel={label}
              testID={options.tabBarButtonTestID}
              onPress={onPress}
              style={{ width: componentSize.bottomNavigationItemWidth, minHeight: size.touchMin, alignItems: 'center', justifyContent: 'center', gap: space[4] }}>
              <View
                style={{
                  paddingHorizontal: space[16],
                  paddingVertical: space[4],
                  borderRadius: radius.full,
                  backgroundColor: focused ? color.bg.brandSubtle : undefined,
                }}>
                <Icon name={tabIcons[route.name] ?? 'home'} tint={tint} />
              </View>
              <AppText
                variant="labelS"
                align="center"
                numberOfLines={1}
                color={focused ? color.text.brand : color.text.secondary}>
                {label}
              </AppText>
            </Pressable>
          );
        })}
      </View>
    </View>
  );
}
