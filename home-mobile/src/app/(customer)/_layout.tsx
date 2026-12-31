// The signed-in customer's records, opened from the Bookings, Payments and Support tabs: an order
// or plan, a visit and its rating, an invoice and its checkout, a receipt. The root layout shows this stack to
// signed-in customers only (a sign-out or a refused session closes it).
import { color } from '@home-service/design-tokens';
import { Stack } from 'expo-router';

export default function CustomerRecordsLayout() {
  return (
    <Stack screenOptions={{ headerShown: false, contentStyle: { backgroundColor: color.bg.canvas } }}>
      <Stack.Screen name="orders/[agreementId]" />
      <Stack.Screen name="visits/[occurrenceId]/index" />
      <Stack.Screen name="visits/[occurrenceId]/rate" />
      <Stack.Screen name="invoices/[invoiceId]" />
      <Stack.Screen name="checkout/[invoiceId]" />
      <Stack.Screen name="receipts/[receiptId]" />
    </Stack>
  );
}
