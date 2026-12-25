// The signed-in customer's account (Figma "Customer app / 20 Profile" and the address frames of
// "Customer app / 04 Address"): personal details, settings, saved addresses, the pin and the
// address details. The root layout shows this stack to signed-in customers only.
import { color } from '@home-service/design-tokens';
import { Stack } from 'expo-router';

import { AddressDraftProvider } from '@/account/address-draft';

export default function AccountLayout() {
  return (
    <AddressDraftProvider>
      <Stack screenOptions={{ headerShown: false, contentStyle: { backgroundColor: color.bg.canvas } }}>
        <Stack.Screen name="details" />
        <Stack.Screen name="settings" />
        <Stack.Screen name="addresses" />
        <Stack.Screen name="address-pin" />
        <Stack.Screen name="address-form" />
      </Stack>
    </AddressDraftProvider>
  );
}
