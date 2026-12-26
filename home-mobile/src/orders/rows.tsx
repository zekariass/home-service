// One record in a list: a visit, an order or plan, an invoice, a receipt. Each opens its screen.
import { color, space } from '@home-service/design-tokens';
import { useRouter } from 'expo-router';
import type { ReactNode } from 'react';
import { View } from 'react-native';

import { formatMoney } from '@/format/money';
import { dateTile, formatInstant, type CalendarDisplay } from '@/format/when';
import { useLocale, useT } from '@/i18n/locale';
import { paymentMethodName, serviceName, type PaymentMethod, type ServiceSummary } from '@/markets/reference-data';
import { AppText } from '@/ui/app-text';
import { Button } from '@/ui/components';
import { Icon } from '@/ui/icon';

import { DateTile, RowCard, Status } from './components';
import { AGREEMENT_CHIP, INVOICE_CHIP, OCCURRENCE_CHIP, RECEIPT_CHIP } from './model';
import type { CustomerAgreementSummary, CustomerInvoiceSummary, CustomerReceiptSummary, CustomerVisitSummary } from './orders-api';
import { visitDateText, visitTimeText, visitTitle } from './texts';

function IconTile({ children }: { readonly children: ReactNode }) {
  return (
    <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ width: space[24], alignItems: 'center' }}>
      {children}
    </View>
  );
}

export function VisitListRow({
  visit,
  services,
  calendar,
}: {
  readonly visit: CustomerVisitSummary;
  readonly services: readonly ServiceSummary[];
  readonly calendar: CalendarDisplay;
}) {
  const t = useT('mobileOrders');
  const { locale } = useLocale();
  const router = useRouter();
  const title = visitTitle(t, serviceName(services, visit.serviceCode, locale), visit.startsAt, visit.endsAt);
  const time = visitTimeText(t, locale, visit.startsAt, visit.endsAt, visit.timeZone);
  const date = visitDateText(locale, visit.startsAt, visit.timeZone);
  const lead = visit.providers.find((provider) => provider.role === 'LEAD') ?? visit.providers[0];
  const status = t(`occurrence.${visit.occurrenceStatus}`);
  const subtitle =
    time === null ? t('time.unavailable') : lead === undefined ? t('visitRow.noProvider', { time }) : t('visitRow.withProvider', { time, name: lead.firstName });
  return (
    <RowCard
      leading={<DateTile tile={dateTile(visit.startsAt, visit.timeZone, calendar)} />}
      title={title}
      subtitle={subtitle}
      trailing={<Status style={OCCURRENCE_CHIP[visit.occurrenceStatus]} label={status} />}
      accessibilityLabel={
        date === null || time === null ? t('visitRow.labelNoTime', { title, status }) : t('visitRow.label', { title, date, time, status })
      }
      onPress={() => router.push({ pathname: '/visits/[occurrenceId]', params: { occurrenceId: visit.occurrenceId } })}
      testID={`visit-${visit.occurrenceId}`}
    />
  );
}

/**
 * `timeZone` is the market's: the list has no time zone (CustomerAgreementSummary), and the
 * market's is the service location's for every market so far (Design §13.2). FOLLOW-UP: the
 * summary could carry `timeZone`, as CustomerAgreement does.
 */
export function OrderListRow({
  order,
  services,
  timeZone,
}: {
  readonly order: CustomerAgreementSummary;
  readonly services: readonly ServiceSummary[];
  readonly timeZone: string | undefined;
}) {
  const t = useT('mobileOrders');
  const { locale } = useLocale();
  const router = useRouter();
  const title = serviceName(services, order.serviceCode, locale) ?? t('service.unknown');
  const kind = t(`kind.${order.kind}`);
  const status = t(`agreement.${order.status}`);
  const next = order.nextOccurrence === undefined || timeZone === undefined ? null : visitDateText(locale, order.nextOccurrence.startsAt, timeZone);
  const subtitle =
    next === null ? t('orderRow.subtitle', { kind, reference: order.reference }) : t('orderRow.subtitleNext', { kind, reference: order.reference, date: next });
  return (
    <RowCard
      leading={
        <IconTile>
          <Icon name="calendarSmall" tint={color.icon.secondary} />
        </IconTile>
      }
      title={title}
      subtitle={subtitle}
      trailing={<Status style={AGREEMENT_CHIP[order.status]} label={status} />}
      accessibilityLabel={t('orderRow.label', { title, kind, reference: order.reference, status })}
      onPress={() => router.push({ pathname: '/orders/[agreementId]', params: { agreementId: order.id } })}
      testID={`order-${order.id}`}
    />
  );
}

export function InvoiceListRow({ invoice }: { readonly invoice: CustomerInvoiceSummary }) {
  const t = useT('mobileOrders');
  const router = useRouter();
  const status = t(`invoiceStatus.${invoice.status}`);
  const total = formatMoney(invoice.total);
  return (
    <RowCard
      leading={
        <IconTile>
          <Icon name="fileText" tint={color.icon.secondary} />
        </IconTile>
      }
      title={t('invoice.title', { number: invoice.number })}
      subtitle={invoice.kind === 'ADDITIONAL' ? t('invoice.rowAdditional', { total }) : total}
      trailing={<Status style={INVOICE_CHIP[invoice.status]} label={status} />}
      accessibilityLabel={t('invoice.rowLabel', { number: invoice.number, total, status })}
      onPress={() => router.push({ pathname: '/invoices/[invoiceId]', params: { invoiceId: invoice.id } })}
      testID={`invoice-${invoice.id}`}
    />
  );
}

export function ReceiptListRow({
  receipt,
  methods,
  timeZone,
}: {
  readonly receipt: CustomerReceiptSummary;
  readonly methods: readonly PaymentMethod[];
  readonly timeZone: string | undefined;
}) {
  const t = useT('mobileOrders');
  const { locale } = useLocale();
  const router = useRouter();
  const status = t(`receiptStatus.${receipt.paymentStatus}`);
  const amount = formatMoney(receipt.amount);
  const method = paymentMethodName(methods, receipt.method, locale);
  const date = timeZone === undefined ? null : (formatInstant(locale, receipt.issuedAt, timeZone)?.date ?? null);
  return (
    <RowCard
      leading={
        <IconTile>
          <Icon name="check" tint={color.icon.success} />
        </IconTile>
      }
      title={date === null ? method : t('receipt.rowTitle', { method, date })}
      subtitle={t('receipt.row', { reference: receipt.reference, amount })}
      trailing={<Status style={RECEIPT_CHIP[receipt.paymentStatus]} label={status} />}
      accessibilityLabel={t('receipt.rowLabel', { reference: receipt.reference, amount, status })}
      onPress={() => router.push({ pathname: '/receipts/[receiptId]', params: { receiptId: receipt.id } })}
      testID={`receipt-${receipt.id}`}
    />
  );
}

/** "Show more" under a list, and why more could not be loaded. */
export function MoreButton({ hasMore, loading, failed, onPress }: { readonly hasMore: boolean; readonly loading: boolean; readonly failed: boolean; readonly onPress: () => void }) {
  const t = useT('mobileOrders');
  if (!hasMore) {
    return null;
  }
  return (
    <View style={{ gap: space[8], alignSelf: 'stretch' }}>
      {failed && (
        <AppText variant="bodyS" color={color.text.danger} accessibilityLiveRegion="polite">
          {t('list.moreFailed')}
        </AppText>
      )}
      <Button kind="secondary" label={t('list.more')} onPress={onPress} disabled={loading} fullWidth testID="list-more" />
    </View>
  );
}
