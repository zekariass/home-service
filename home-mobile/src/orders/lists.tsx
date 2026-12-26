// The customer's lists, page by page: upcoming and past visits, orders and plans, invoices and
// receipts (Figma "Bookings / Scheduled visits" 28:2332, "Payments / Invoices" 32:3852). Each
// loads when it is shown, reloads when its screen comes back into view (after a rating, a
// confirmation), and keeps nothing on the phone (src/orders/orders-api.ts, "Personal data").
import { space } from '@home-service/design-tokens';
import { useFocusEffect } from 'expo-router';
import { useCallback, useRef, type ReactNode } from 'react';
import { View } from 'react-native';

import { useT } from '@/i18n/locale';
import { useMarket, usePaymentMethods, useServicesCatalogue } from '@/markets/reference-data';
import { LoadError } from '@/shell/states';
import { EmptyState, Skeleton } from '@/ui/components';
import type { IconName } from '@/ui/icon';

import {
  listMyAgreements,
  listMyInvoices,
  listMyReceipts,
  listMyVisits,
  type CustomerAgreementSummary,
  type CustomerInvoiceSummary,
  type CustomerReceiptSummary,
  type CustomerVisitSummary,
  type VisitPeriod,
} from './orders-api';
import { usePagedList, type PagedList, type PageLoader } from './paged';
import { InvoiceListRow, MoreButton, OrderListRow, ReceiptListRow, VisitListRow } from './rows';
import { useCalendarDisplay } from './texts';

/** Reloads a list each time its screen comes back into view, not the first time. */
function useReloadOnReturn(reload: () => void): void {
  const appeared = useRef(false);
  useFocusEffect(
    useCallback(() => {
      if (appeared.current) {
        reload();
      }
      appeared.current = true;
    }, [reload]),
  );
}

export function ListSkeleton() {
  return (
    <View style={{ gap: space[8] }} testID="list-loading">
      <Skeleton height={76} />
      <Skeleton height={76} />
      <Skeleton height={76} />
    </View>
  );
}

function PagedContent<T>({
  list,
  empty,
  testID,
  children,
}: {
  readonly list: PagedList<T>;
  readonly empty: { readonly icon: IconName; readonly title: string; readonly body: string; readonly action?: ReactNode };
  readonly testID: string;
  readonly children: (item: T) => ReactNode;
}) {
  useReloadOnReturn(list.reload);
  if (list.state.status === 'loading') {
    return <ListSkeleton />;
  }
  if (list.state.status === 'error') {
    return <LoadError error={list.state.error} onRetry={list.reload} />;
  }
  if (list.items.length === 0) {
    return <EmptyState icon={empty.icon} title={empty.title} body={empty.body} action={empty.action} />;
  }
  return (
    <View style={{ gap: space[8], alignSelf: 'stretch' }} testID={testID}>
      {list.items.map(children)}
      <MoreButton hasMore={list.hasMore} loading={list.loadingMore} failed={list.moreFailed} onPress={list.loadMore} />
    </View>
  );
}

export function VisitsList({ period, emptyAction }: { readonly period: VisitPeriod; readonly emptyAction?: ReactNode }) {
  const t = useT('mobileOrders');
  const services = useServicesCatalogue().state;
  const calendar = useCalendarDisplay();
  const load = useCallback<PageLoader<CustomerVisitSummary>>((api, cursor, signal) => listMyVisits(api, { period, cursor, signal }), [period]);
  const list = usePagedList(load);
  const items = services.status === 'ready' ? services.data.items : [];
  const empty =
    period === 'UPCOMING'
      ? { icon: 'calendarLarge' as const, title: t('visits.emptyUpcoming.title'), body: t('visits.emptyUpcoming.body'), action: emptyAction }
      : { icon: 'calendarLarge' as const, title: t('visits.emptyPast.title'), body: t('visits.emptyPast.body') };
  return (
    <PagedContent list={list} empty={empty} testID={`visits-${period.toLowerCase()}`}>
      {(visit) => <VisitListRow key={visit.occurrenceId} visit={visit} services={items} calendar={calendar} />}
    </PagedContent>
  );
}

const loadOrders: PageLoader<CustomerAgreementSummary> = (api, cursor, signal) => listMyAgreements(api, { cursor, signal });
const loadInvoices: PageLoader<CustomerInvoiceSummary> = (api, cursor, signal) => listMyInvoices(api, { cursor, signal });
const loadReceipts: PageLoader<CustomerReceiptSummary> = (api, cursor, signal) => listMyReceipts(api, { cursor, signal });

export function OrdersList({ emptyBody, testID = 'orders' }: { readonly emptyBody?: string; readonly testID?: string }) {
  const t = useT('mobileOrders');
  const services = useServicesCatalogue().state;
  const market = useMarket().state;
  const list = usePagedList(loadOrders);
  const items = services.status === 'ready' ? services.data.items : [];
  const timeZone = market.status === 'ready' ? market.data.timeZone : undefined;
  return (
    <PagedContent list={list} empty={{ icon: 'calendarLarge', title: t('orders.empty.title'), body: emptyBody ?? t('orders.empty.body') }} testID={testID}>
      {(order) => <OrderListRow key={order.id} order={order} services={items} timeZone={timeZone} />}
    </PagedContent>
  );
}

export function InvoicesList() {
  const t = useT('mobileOrders');
  const list = usePagedList(loadInvoices);
  return (
    <PagedContent list={list} empty={{ icon: 'card', title: t('invoices.empty.title'), body: t('invoices.empty.body') }} testID="invoices">
      {(invoice) => <InvoiceListRow key={invoice.id} invoice={invoice} />}
    </PagedContent>
  );
}

export function ReceiptsList() {
  const t = useT('mobileOrders');
  const methods = usePaymentMethods().state;
  const market = useMarket().state;
  const list = usePagedList(loadReceipts);
  const items = methods.status === 'ready' ? methods.data.items : [];
  const timeZone = market.status === 'ready' ? market.data.timeZone : undefined;
  return (
    <PagedContent list={list} empty={{ icon: 'card', title: t('receipts.empty.title'), body: t('receipts.empty.body') }} testID="receipts">
      {(receipt) => <ReceiptListRow key={receipt.id} receipt={receipt} methods={items} timeZone={timeZone} />}
    </PagedContent>
  );
}
