// One invoice (Figma "Invoice detail / Paid", 32:3999; billing.yaml getMyInvoice): its total,
// credits, payments and what is left, its lines, its credit notes and the receipts of the
// payments allocated to it. Every amount is shown as the API sent it, never computed here. "Pay"
// opens the checkout (P1.M3, src/payments/) while the invoice owes. Nothing of it is kept on the
// phone.
import { color, space } from '@home-service/design-tokens';
import { useLocalSearchParams, useRouter } from 'expo-router';
import { useCallback } from 'react';
import { View } from 'react-native';

import { ApiError } from '@/api/client';
import { formatMoney } from '@/format/money';
import { formatLocalDate } from '@/format/when';
import { useLocale, useT } from '@/i18n/locale';
import { useMarket, usePaymentMethods } from '@/markets/reference-data';
import { LabelValue, Status } from '@/orders/components';
import { useLiveResource, type Loader } from '@/orders/live-resource';
import { INVOICE_CHIP } from '@/orders/model';
import { getMyInvoice, idParam, type CustomerInvoice } from '@/orders/orders-api';
import { checkoutHref } from '@/payments/links';
import { canPayInvoice } from '@/payments/model';
import { ReceiptListRow } from '@/orders/rows';
import { instantText } from '@/orders/texts';
import { LoadError, OfflineNotice } from '@/shell/states';
import { AppText } from '@/ui/app-text';
import { BackAppBar, Button, Card, EmptyState, SectionHeader, Skeleton } from '@/ui/components';
import { Screen } from '@/ui/screen';

export default function InvoiceScreen() {
  const t = useT('mobileOrders');
  const shell = useT('mobileShell');
  const router = useRouter();
  const params = useLocalSearchParams<{ invoiceId?: string }>();
  const invoiceId = idParam(params.invoiceId);
  const load = useCallback<Loader<CustomerInvoice>>((api, signal) => getMyInvoice(api, invoiceId!, signal), [invoiceId]);
  const { state, reload } = useLiveResource(invoiceId === undefined ? null : load);
  const title = state.status === 'ready' ? t('invoice.title', { number: state.data.number }) : t('tabs.invoices');
  const appBar = <BackAppBar title={title} backLabel={shell('actions.back')} onBack={() => router.back()} />;

  if (invoiceId === undefined || (state.status === 'error' && state.error instanceof ApiError && state.error.kind === 'http' && state.error.status === 404)) {
    return (
      <Screen appBar={appBar}>
        <EmptyState icon="card" title={t('errors.notFound')} body={t('invoice.notFoundBody')} />
      </Screen>
    );
  }
  return (
    <Screen appBar={appBar}>
      <OfflineNotice />
      {state.status === 'loading' && <Skeleton height={240} />}
      {state.status === 'error' && <LoadError error={state.error} onRetry={reload} />}
      {state.status === 'ready' && <InvoiceDetail invoice={state.data} />}
    </Screen>
  );
}

function InvoiceDetail({ invoice }: { readonly invoice: CustomerInvoice }) {
  const t = useT('mobileOrders');
  const payments = useT('mobilePayments');
  const { locale } = useLocale();
  const router = useRouter();
  const market = useMarket().state;
  const methods = usePaymentMethods().state;
  const timeZone = market.status === 'ready' ? market.data.timeZone : undefined;
  const issued = instantText(t, locale, invoice.issuedAt, timeZone);
  const due = instantText(t, locale, invoice.dueAt, timeZone);
  const start = invoice.periodStartsOn === undefined ? null : formatLocalDate(locale, invoice.periodStartsOn);
  const end = invoice.periodEndsOn === undefined ? null : formatLocalDate(locale, invoice.periodEndsOn);
  return (
    <>
      <Card>
        <View style={{ flexDirection: 'row', alignItems: 'flex-start', gap: space[12] }}>
          <View style={{ flex: 1, gap: space[2] }}>
            <AppText variant="labelM" color={color.text.secondary}>
              {t(`invoice.kind.${invoice.kind}`)}
            </AppText>
            <AppText variant="titleL" accessibilityRole="header" testID="invoice-total">
              {formatMoney(invoice.total)}
            </AppText>
          </View>
          <Status style={INVOICE_CHIP[invoice.status]} label={t(`invoiceStatus.${invoice.status}`)} testID="invoice-status" />
        </View>
        <View style={{ gap: space[8] }}>
          {start !== null && end !== null && <LabelValue label={t('invoice.period')} value={t('invoice.periodRange', { start, end })} />}
          {issued !== null && <LabelValue label={t('invoice.issued')} value={issued} />}
          {due !== null && <LabelValue label={t('invoice.dueBy')} value={due} />}
          <LabelValue label={t('invoice.total')} value={formatMoney(invoice.total)} />
          <LabelValue label={t('invoice.credited')} value={formatMoney(invoice.credited)} />
          <LabelValue label={t('invoice.paid')} value={formatMoney(invoice.paid)} />
          <LabelValue label={t('invoice.balance')} value={formatMoney(invoice.balance)} strong testID="invoice-balance" />
        </View>
        {canPayInvoice(invoice) && (
          <Button
            label={payments('invoice.pay')}
            onPress={() => router.push(checkoutHref(invoice.id))}
            fullWidth
            testID="invoice-pay"
          />
        )}
        <Button
          kind="tertiary"
          size="small"
          label={t('invoice.order')}
          onPress={() => router.push({ pathname: '/orders/[agreementId]', params: { agreementId: invoice.agreementId } })}
          testID="invoice-open-order"
        />
      </Card>
      {invoice.lines.length > 0 && (
        <Card>
          <AppText variant="titleS" accessibilityRole="header">
            {t('invoice.lines')}
          </AppText>
          <View style={{ gap: space[8] }} testID="invoice-lines">
            {invoice.lines.map((line) => (
              <View key={line.lineNumber} style={{ gap: space[2] }}>
                <LabelValue label={t(`invoice.item.${line.item}`)} value={formatMoney(line.amount)} />
                <AppText variant="bodyS" color={color.text.secondary}>
                  {t('invoice.line', { quantity: line.quantity, unit: formatMoney(line.unitAmount) })}
                </AppText>
              </View>
            ))}
          </View>
        </Card>
      )}
      {invoice.creditNotes.length > 0 && (
        <Card>
          <AppText variant="titleS" accessibilityRole="header">
            {t('invoice.creditNotes')}
          </AppText>
          {invoice.creditNotes.map((note) => (
            <LabelValue
              key={note.id}
              label={t('invoice.creditNote', { number: note.number, reason: t(`invoice.creditReason.${note.reason}`) })}
              value={formatMoney(note.amount)}
            />
          ))}
        </Card>
      )}
      <View style={{ gap: space[8] }}>
        <SectionHeader title={t('invoice.payments')} />
        {invoice.receipts.length === 0 ? (
          <AppText variant="bodyM" color={color.text.secondary}>
            {t('invoice.paymentsEmpty')}
          </AppText>
        ) : (
          invoice.receipts.map((receipt) => (
            <ReceiptListRow key={receipt.id} receipt={receipt} methods={methods.status === 'ready' ? methods.data.items : []} timeZone={timeZone} />
          ))
        )}
      </View>
    </>
  );
}
