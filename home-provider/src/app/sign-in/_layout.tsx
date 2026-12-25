// Phone sign-in (Figma "Provider / Sign in / Phone", node 43:78; the code and paused screens reuse
// the customer pattern, as the frame's note says): the phone number, the code, and the paused
// state after too many tries. The screens share one sign-in's state in memory (sign-in-flow.tsx).
// The root layout only shows this stack to signed-out providers, so a successful sign-in closes it.
import { color } from '@home-service/design-tokens';
import { Stack } from 'expo-router';

import { SignInFlowProvider } from '@/sign-in/sign-in-flow';

export default function SignInLayout() {
  return (
    <SignInFlowProvider>
      <Stack screenOptions={{ headerShown: false, contentStyle: { backgroundColor: color.bg.canvas } }}>
        <Stack.Screen name="index" />
        <Stack.Screen name="code" />
        <Stack.Screen name="paused" />
      </Stack>
    </SignInFlowProvider>
  );
}
