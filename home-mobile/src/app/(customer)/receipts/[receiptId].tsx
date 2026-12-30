// The receipt of one payment (billing.yaml getMyReceipt): the amount and method, when it was
// confirmed, and what it paid. Every amount is shown as the API sent it.
//
// OPEN-QUESTION (billing.yaml P1.W0-C Q7, decision D6, Design §10.5 and §19 item 6): the
// market's receipt rules (a receipt number series, the seller's details and the tax breakdown) are
// not configured. Until they are, `number`, `seller` and `taxLines` are absent and the screen is
// titled "Payment confirmation", not "Receipt": it never presents itself as a tax receipt. Only
// a receipt with all three is titled "Receipt {number}"; a number alone is shown as a detail. The
// seller and tax sections show when the API sends them.
import { color, space } from '@home-service/design-tokens';
import { useLocalSearchParams, useRouter } from 'expo-router';
import { useCallback } from 'react';
import { View } from 'react-native';

import { ApiError } from '@/api/client';
import { formatMoney } from '@/format/money';
import { useLocale, useT } from '@/i18n/locale';
import { paymentMethodName, useMarket, usePaymentMethods } from '@/markets/reference-data';
import { LabelValue, RowCard, Status } from '@/orders/components';
import { useLiveResource, type Loader } from '@/orders/live-resource';
import { RECEIPT_CHIP } from '@/orders/model';
import { getMyReceipt, idParam, type CustomerReceipt } from '@/orders/orders-api';
import { instantText } from '@/orders/texts';
import { LoadError, OfflineNotice } from '@/shell/states';
import { AppText } from '@/ui/app-text';
import { BackAppBar, Card, EmptyState, SectionHeader, Skeleton } from '@/ui/components';
import { Icon } from '@/ui/icon';
import { Screen } from '@/ui/screen';

/**
 * A receipt only with its number, the seller's details and the tax lines (billing.yaml Q7);
 * anything less is a payment confirmation, even with a number.
 */
function isFullReceipt(receipt: Pick<CustomerReceipt, 'number' | 'seller' | 'taxLines'>): boolean {
  return receipt.number !== undefined && receipt.seller !== undefined && receipt.taxLines !== undefined && receipt.taxLines.length > 0;
}

function receiptTitle(t: ReturnType<typeof useT<'mobileOrders'>>, receipt: Pick<CustomerReceipt, 'number' | 'seller' | 'taxLines'>): string {
  return isFullReceipt(receipt) ? t('receipt.numbered', { number: receipt.number! }) : t('receipt.confirmation');
}

export default function ReceiptScreen() {
  const t = useT('mobileOrders');
  const shell = useT('mobileShell');
  const router = useRouter();
  const params = useLocalSearchParams<{ receiptId?: string }>();
  const receiptId = idParam(params.receiptId);
  const load = useCallback<Loader<CustomerReceipt>>((api, signal) => getMyReceipt(api, receiptId!, signal), [receiptId]);
  const { state, reload } = useLiveResource(receiptId === undefined ? null : load);
  const title = state.status === 'ready' ? receiptTitle(t, state.data) : t('receipt.confirmation');
  const appBar = <BackAppBar title={title} backLabel={shell('actions.back')} onBack={() => router.back()} />;

  if (receiptId === undefined || (state.status === 'error' && state.error instanceof ApiError && state.error.kind === 'http' && state.error.status === 404)) {
    return (
      <Screen appBar={appBar}>
        <EmptyState icon="card" title={t('errors.notFound')} body={t('receipt.notFoundBody')} />
      </Screen>
    );
  }
  return (
    <Screen appBar={appBar}>
      <OfflineNotice />
      {state.status === 'loading' && <Skeleton height={240} />}
      {state.status === 'error' && <LoadError error={state.error} onRetry={reload} />}
      {state.status === 'ready' && <ReceiptDetail receipt={state.data} />}
    </Screen>
  );
}

function ReceiptDetail({ receipt }: { readonly receipt: CustomerReceipt }) {
  const t = useT('mobileOrders');
  const { locale } = useLocale();
  const router = useRouter();
  const market = useMarket().state;
  const methods = usePaymentMethods().state;
  const timeZone = market.status === 'ready' ? market.data.timeZone : undefined;
  const method = paymentMethodName(methods.status === 'ready' ? methods.data.items : [], receipt.method, locale);
  const confirmed = instantText(t, locale, receipt.confirmedAt, timeZone);
  return (
    <>
      <Card>
        <View style={{ flexDirection: 'row', alignItems: 'flex-start', gap: space[12] }}>
          <View style={{ flex: 1, gap: space[2] }}>
            <AppText variant="labelM" color={color.text.secondary} accessibilityRole="header" testID="receipt-title">
              {receiptTitle(t, receipt)}
            </AppText>
            <AppText variant="titleL" testID="receipt-amount">
              {formatMoney(receipt.amount)}
            </AppText>
          </View>
          <Status style={RECEIPT_CHIP[receipt.paymentStatus]} label={t(`receiptStatus.${receipt.paymentStatus}`)} testID="receipt-status" />
        </View>
        {!isFullReceipt(receipt) && (
          <AppText variant="bodyS" color={color.text.secondary}>
            {t('receipt.confirmationBody')}
          </AppText>
        )}
        <View style={{ gap: space[8] }}>
          <LabelValue label={t('receipt.method')} value={method} testID="receipt-method" />
          {confirmed !== null && <LabelValue label={t('receipt.confirmedAt')} value={confirmed} />}
          <LabelValue label={t('receipt.reference')} value={receipt.reference} />
          {receipt.number !== undefined && <LabelValue label={t('receipt.number')} value={receipt.number} />}
        </View>
      </Card>
      <View style={{ gap: space[8] }}>
        <SectionHeader title={t('receipt.paid')} />
        {receipt.allocations.map((allocation) => {
          const number = t('receipt.invoice', { number: allocation.invoiceNumber });
          const amount = formatMoney(allocation.amount);
          return (
            <RowCard
              key={allocation.invoiceId}
              leading={<Icon name="fileText" tint={color.icon.secondary} />}
              title={number}
              subtitle={amount}
              accessibilityLabel={t('receipt.allocationLabel', { invoice: number, amount })}
              onPress={() => router.push({ pathname: '/invoices/[invoiceId]', params: { invoiceId: allocation.invoiceId } })}
              testID={`receipt-invoice-${allocation.invoiceId}`}
            />
          );
        })}
      </View>
      {receipt.seller !== undefined && (
        <Card>
          <AppText variant="titleS" accessibilityRole="header">
            {t('receipt.seller')}
          </AppText>
          <AppText variant="bodyM">{receipt.seller.legalName}</AppText>
          <LabelValue label={t('receipt.taxNumber')} value={receipt.seller.taxRegistrationNumber} />
          {receipt.seller.address !== undefined && <LabelValue label={t('receipt.sellerAddress')} value={receipt.seller.address} />}
        </Card>
      )}
      {receipt.taxLines !== undefined && receipt.taxLines.length > 0 && (
        <Card>
          <AppText variant="titleS" accessibilityRole="header">
            {t('receipt.taxes')}
          </AppText>
          {receipt.taxLines.map((line) => (
            <View key={line.taxCode} style={{ gap: space[2] }}>
              <LabelValue label={t('receipt.taxLine', { code: line.taxCode, rate: line.ratePercent })} value={formatMoney(line.amount)} />
              <AppText variant="bodyS" color={color.text.secondary}>
                {t('receipt.taxable', { amount: formatMoney(line.taxableAmount) })}
              </AppText>
            </View>
          ))}
        </Card>
      )}
    </>
  );
}
