// One order or plan (Figma "Order details / Recurring plan" 28:2151 and "Recurring plan /
// Upcoming cycle" 32:3596; scheduling.yaml getMyAgreement): what was agreed, its schedule, its
// price as the API sent it, its address, its upcoming visits and its invoices. A field the API
// leaves out (scheduling.yaml `withheld`, billing's payer-only invoices) is not shown. Nothing of
// it is kept on the phone.
//
// Not built from the frames (other tasks, Follow-ups): pausing, skipping or changing a plan
// (P1.N2) and paying an invoice (P1.M3).
import { color, space } from '@home-service/design-tokens';
import { useLocalSearchParams, useRouter } from 'expo-router';
import { useCallback } from 'react';
import { View } from 'react-native';

import { addressSummary } from '@/account/address-summary';
import { ApiError } from '@/api/client';
import { formatMoney } from '@/format/money';
import { formatLocalDate } from '@/format/when';
import { useLocale, useT } from '@/i18n/locale';
import { serviceName, useAddressSchema, useCities, useServicesCatalogue, useSubCities } from '@/markets/reference-data';
import { LabelValue, Status } from '@/orders/components';
import { useLiveResource, type Loader } from '@/orders/live-resource';
import { AGREEMENT_CHIP } from '@/orders/model';
import {
  getMyAgreement,
  idParam,
  listMyInvoices,
  listMyVisits,
  type CustomerAgreement,
  type CustomerInvoiceSummary,
  type CustomerVisitSummary,
} from '@/orders/orders-api';
import { usePagedList, type PageLoader } from '@/orders/paged';
import { InvoiceListRow, MoreButton, VisitListRow } from '@/orders/rows';
import { instantText, scheduleText, useCalendarDisplay } from '@/orders/texts';
import { LoadError, OfflineNotice } from '@/shell/states';
import { AppText } from '@/ui/app-text';
import { BackAppBar, Card, EmptyState, SectionHeader, Skeleton } from '@/ui/components';
import { Screen } from '@/ui/screen';

export default function OrderScreen() {
  const t = useT('mobileOrders');
  const shell = useT('mobileShell');
  const router = useRouter();
  const params = useLocalSearchParams<{ agreementId?: string }>();
  const agreementId = idParam(params.agreementId);
  const load = useCallback<Loader<CustomerAgreement>>((api, signal) => getMyAgreement(api, agreementId!, signal), [agreementId]);
  const { state, reload } = useLiveResource(agreementId === undefined ? null : load);
  const title = state.status === 'ready' ? t('order.title', { reference: state.data.reference }) : t('tabs.orders');
  const appBar = <BackAppBar title={title} backLabel={shell('actions.back')} onBack={() => router.back()} />;

  if (agreementId === undefined || (state.status === 'error' && state.error instanceof ApiError && state.error.kind === 'http' && state.error.status === 404)) {
    return (
      <Screen appBar={appBar}>
        <EmptyState icon="calendarLarge" title={t('errors.notFound')} body={t('order.notFoundBody')} />
      </Screen>
    );
  }
  return (
    <Screen appBar={appBar}>
      <OfflineNotice />
      {state.status === 'loading' && <Skeleton height={200} />}
      {state.status === 'error' && <LoadError error={state.error} onRetry={reload} />}
      {state.status === 'ready' && (
        <>
          <OrderSummary order={state.data} />
          <OrderVisits agreementId={state.data.id} />
          <OrderInvoices agreementId={state.data.id} />
        </>
      )}
    </Screen>
  );
}

/**
 * The price label. scheduling.yaml: `agreedPrice` is one occurrence's price, or one month's for a
 * placement.
 * OPEN-QUESTION (booking.yaml Q9, P1.A0-C): whether a recurring plan's offer price is per visit
 * or per period is not decided; the contract's placeholder is per occurrence, so the label says
 * "per visit".
 */
function priceLabel(t: ReturnType<typeof useT<'mobileOrders'>>, order: CustomerAgreement): string {
  return order.kind === 'PLACEMENT' ? t('order.pricePerMonth') : t('order.pricePerVisit');
}

function OrderSummary({ order }: { readonly order: CustomerAgreement }) {
  const t = useT('mobileOrders');
  const { locale } = useLocale();
  const services = useServicesCatalogue().state;
  const schema = useAddressSchema().state;
  const cities = useCities().state;
  const cityField = schema.status === 'ready' ? schema.data.fields.find((field) => field.inputType === 'CITY') : undefined;
  const subCities = useSubCities(cityField === undefined || order.serviceLocation === undefined ? undefined : order.serviceLocation.values[cityField.key]).state;
  const service = serviceName(services.status === 'ready' ? services.data.items : [], order.serviceCode, locale) ?? t('service.unknown');
  const schedule = scheduleText(t, locale, order.schedule);
  const address =
    order.serviceLocation === undefined
      ? undefined
      : addressSummary(order.serviceLocation, {
          schema: schema.status === 'ready' ? schema.data : undefined,
          cities: cities.status === 'ready' ? cities.data.items : [],
          subCities: subCities.status === 'ready' ? subCities.data.items : [],
          locale,
          join: (area, detail) => t('order.addressSummary', { area, detail }),
        });
  const startsOn = order.schedule.type === 'WEEKLY' ? formatLocalDate(locale, order.schedule.startsOn) : null;
  const endsOn = order.schedule.type === 'WEEKLY' && order.schedule.endsOn !== undefined ? formatLocalDate(locale, order.schedule.endsOn) : null;
  const next = instantText(t, locale, order.nextOccurrence?.startsAt, order.timeZone);
  return (
    <Card>
      <View style={{ flexDirection: 'row', alignItems: 'flex-start', gap: space[12] }}>
        <AppText variant="titleM" accessibilityRole="header" style={{ flex: 1 }}>
          {service}
        </AppText>
        <Status style={AGREEMENT_CHIP[order.status]} label={t(`agreement.${order.status}`)} testID="order-status" />
      </View>
      {schedule !== null && (
        <AppText variant="bodyM" color={color.text.secondary} testID="order-schedule">
          {schedule}
        </AppText>
      )}
      <View style={{ gap: space[8] }}>
        <LabelValue label={t('order.kind')} value={t(`kind.${order.kind}`)} />
        <LabelValue label={t('order.reference')} value={order.reference} />
        {startsOn !== null && <LabelValue label={t('order.from')} value={startsOn} />}
        {endsOn !== null && <LabelValue label={t('order.until')} value={endsOn} />}
        {order.agreedPrice !== undefined && <LabelValue label={priceLabel(t, order)} value={formatMoney(order.agreedPrice)} strong testID="order-price" />}
        {address !== undefined && <LabelValue label={t('order.address')} value={address} />}
        {next !== null && <LabelValue label={t('order.next')} value={next} />}
      </View>
    </Card>
  );
}

function OrderVisits({ agreementId }: { readonly agreementId: string }) {
  const t = useT('mobileOrders');
  const services = useServicesCatalogue().state;
  const calendar = useCalendarDisplay();
  const load = useCallback<PageLoader<CustomerVisitSummary>>(
    (api, cursor, signal) => listMyVisits(api, { period: 'UPCOMING', agreementId, cursor, signal }),
    [agreementId],
  );
  const list = usePagedList(load);
  const items = services.status === 'ready' ? services.data.items : [];
  return (
    <View style={{ gap: space[8] }}>
      <SectionHeader title={t('order.visits')} />
      {list.state.status === 'loading' && <Skeleton height={76} />}
      {list.state.status === 'error' && <LoadError error={list.state.error} onRetry={list.reload} />}
      {list.state.status === 'ready' &&
        (list.items.length === 0 ? (
          <AppText variant="bodyM" color={color.text.secondary}>
            {t('order.visitsEmpty')}
          </AppText>
        ) : (
          <View style={{ gap: space[8] }} testID="order-visits">
            {list.items.map((visit) => (
              <VisitListRow key={visit.occurrenceId} visit={visit} services={items} calendar={calendar} />
            ))}
            <MoreButton hasMore={list.hasMore} loading={list.loadingMore} failed={list.moreFailed} onPress={list.loadMore} />
          </View>
        ))}
    </View>
  );
}

function OrderInvoices({ agreementId }: { readonly agreementId: string }) {
  const t = useT('mobileOrders');
  const load = useCallback<PageLoader<CustomerInvoiceSummary>>((api, cursor, signal) => listMyInvoices(api, { agreementId, cursor, signal }), [agreementId]);
  const list = usePagedList(load);
  return (
    <View style={{ gap: space[8] }}>
      <SectionHeader title={t('order.invoices')} />
      {list.state.status === 'loading' && <Skeleton height={76} />}
      {list.state.status === 'error' && <LoadError error={list.state.error} onRetry={list.reload} />}
      {list.state.status === 'ready' &&
        (list.items.length === 0 ? (
          <AppText variant="bodyM" color={color.text.secondary}>
            {t('order.invoicesEmpty')}
          </AppText>
        ) : (
          <View style={{ gap: space[8] }} testID="order-invoices">
            {list.items.map((invoice) => (
              <InvoiceListRow key={invoice.id} invoice={invoice} />
            ))}
            <MoreButton hasMore={list.hasMore} loading={list.loadingMore} failed={list.moreFailed} onPress={list.loadMore} />
          </View>
        ))}
    </View>
  );
}
