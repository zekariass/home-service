// An accepted job (Figma "Provider / Job detail / Accepted" 47:1056): when, where, the pay,
// and from `detailsAvailableFrom` the address, the customer's first name and their notes
// (assignment.yaml getMyJob). Readable offline: it shows the copy saved on this phone first
// (saved-jobs.ts), then the server's answer when online. A 404 means the job is no longer this
// provider's: what was saved of it is deleted and the screen says so.
// Not in this task: SOS (P1.K2), check-in and the visit actions (fulfilment, P1.K2), directions
// and the map pin (not kept offline), calling or messaging the customer (no contact details in
// the contract: the provider reaches the customer through operations), the household
// preferences and tasks (service form answers, not in MyJob), reporting an unsafe household
// (P1.K2), and withdrawing (withdrawFromMyJob; follow-up).
import { color, radius, space } from '@home-service/design-tokens';
import { useLocalSearchParams, useRouter } from 'expo-router';
import { ActivityIndicator, View } from 'react-native';

import { formatMoney } from '@/format/money';
import { useLocale, useT } from '@/i18n/locale';
import { PayLines, useJobText } from '@/jobs/job-cards';
import { OfflineWithoutCopyError, useJob } from '@/jobs/jobs-context';
import { fieldLabel, useAddressSchema, useServiceList, type AddressSchema } from '@/jobs/reference-data';
import { keepUntil, type SavedJob } from '@/jobs/saved-jobs';
import { formatInstant } from '@/markets/markets';
import { useNetworkStatus } from '@/network/network-status';
import { OfflineBanner } from '@/shell/tab-placeholder';
import { AppText } from '@/ui/app-text';
import { BackAppBar, Banner, Button, Card, DetailRow, EarningsBox, ErrorState, StatusChip } from '@/ui/components';
import { componentSize } from '@/ui/metrics';
import { Centered, Screen } from '@/ui/screen';

export default function JobScreen() {
  const t = useT('providerJobs');
  const common = useT('common');
  const router = useRouter();
  const { assignmentId } = useLocalSearchParams<{ assignmentId: string }>();
  const offline = useNetworkStatus() === 'offline';
  const { state, reload } = useJob(assignmentId);
  const back = () => (router.canGoBack() ? router.back() : router.replace('/'));

  let body;
  if (state.status === 'loading') {
    body = (
      <Centered>
        <View style={{ alignItems: 'center', gap: space[12] }}>
          <ActivityIndicator color={color.icon.brand} />
          <AppText variant="bodyM" color={color.text.secondary}>
            {common('status.loading')}
          </AppText>
        </View>
      </Centered>
    );
  } else if (state.status === 'expired') {
    body = (
      <View style={{ gap: space[16] }}>
        <Banner tone="info" icon="info" title={t('job.detailsEnded')} testID="job-expired" />
        <Button kind="secondary" label={t('backToJobs')} onPress={() => router.replace('/')} fullWidth />
      </View>
    );
  } else if (state.status === 'gone') {
    body = (
      <View style={{ gap: space[16] }}>
        <Banner tone="info" icon="info" title={t('job.gone.title')} body={t('job.gone.body')} testID="job-gone" />
        <Button kind="secondary" label={t('backToJobs')} onPress={() => router.replace('/')} fullWidth />
      </View>
    );
  } else if (state.status === 'error') {
    body =
      state.error instanceof OfflineWithoutCopyError ? (
        <Banner tone="info" icon="info" title={t('job.offlineNoCopy')} testID="job-offline-no-copy" />
      ) : (
        <ErrorState title={t('error.title')} body={t('error.body')} retryLabel={common('actions.retry')} onRetry={reload} />
      );
  } else {
    body = <JobDetails job={state.job} saved={state.fromCache} />;
  }

  return (
    <Screen appBar={<BackAppBar title={t('job.appBar')} backLabel={t('back')} onBack={back} />}>
      {offline && <OfflineBanner />}
      {body}
    </Screen>
  );
}

function JobDetails({ job, saved }: { readonly job: SavedJob; readonly saved: boolean }) {
  const t = useT('providerJobs');
  const { locale } = useLocale();
  const services = useServiceList();
  const schema = useAddressSchema();
  const text = useJobText(services);
  const at = (instant: string | number) => {
    const formatted = formatInstant(locale, new Date(instant), job.timeZone);
    return formatted === null ? t('time.unavailable') : `${formatted.date} · ${formatted.time}`;
  };
  return (
    <View style={{ gap: space[16] }}>
      <StatusChip tone={saved ? 'neutral' : 'success'} label={saved ? t('status.saved') : t('status.ACCEPTED')} testID="job-status" />
      <Card>
        <AppText variant="titleM" accessibilityRole="header">
          {text.title(job)}
        </AppText>
        <DetailRow icon="clock" text={text.time(job)} />
        <DetailRow icon="pin" text={text.area(job)} />
        <DetailRow icon="sparkles" text={t(`role.${job.role}`)} />
        <EarningsBox label={t('pay.youEarn')} amount={formatMoney(job.pay.total)} note={job.pay.publicHoliday ? t('pay.publicHoliday') : undefined}>
          <PayLines pay={job.pay} duration={text.duration} />
        </EarningsBox>
      </Card>
      {job.details !== undefined ? (
        <>
          <Card>
            <AppText variant="labelM" color={color.text.secondary}>
              {t('job.address')}
            </AppText>
            <AddressLines values={job.details.serviceAddress.values} schema={schema} />
          </Card>
          <Card>
            <AppText variant="labelM" color={color.text.secondary}>
              {t('job.customer')}
            </AppText>
            <View style={{ flexDirection: 'row', alignItems: 'center', gap: space[12] }}>
              <View
                accessibilityElementsHidden
                importantForAccessibility="no-hide-descendants"
                style={{
                  width: componentSize.optionIconTile,
                  height: componentSize.optionIconTile,
                  borderRadius: radius.full,
                  backgroundColor: color.bg.brandSubtle,
                  alignItems: 'center',
                  justifyContent: 'center',
                }}>
                <AppText variant="labelL" color={color.text.brand}>
                  {job.details.customerFirstName.slice(0, 1)}
                </AppText>
              </View>
              <AppText variant="bodyL" testID="job-customer">
                {job.details.customerFirstName}
              </AppText>
            </View>
            {job.details.customerNotes !== undefined && (
              <View style={{ gap: space[4] }}>
                <AppText variant="labelM" color={color.text.secondary}>
                  {t('job.notes')}
                </AppText>
                <AppText variant="bodyM" testID="job-notes">
                  {job.details.customerNotes}
                </AppText>
              </View>
            )}
          </Card>
          <AppText variant="caption" color={color.text.tertiary} testID="job-saved-until">
            {t('job.savedUntil', { time: at(keepUntil(job)) })}
          </AppText>
        </>
      ) : (
        <Banner
          tone="info"
          icon="info"
          title={
            job.detailsStatus === 'WITHHELD'
              ? t('job.detailsWithheld')
              : job.detailsStatus === 'ENDED'
                ? t('job.detailsEnded')
                : t('job.detailsLater', { time: at(job.detailsAvailableFrom) })
          }
          testID="job-details-status"
        />
      )}
    </View>
  );
}

/**
 * The address's text values with their labels, in the market's field order (getAddressSchema).
 * City and sub-city are IDs: the area above names them. The map pin is not kept.
 */
function AddressLines({ values, schema }: { readonly values: Readonly<Record<string, string>>; readonly schema: AddressSchema | undefined }) {
  const { locale } = useLocale();
  const lines =
    schema === undefined
      ? Object.entries(values)
          .filter(([key]) => key !== 'location' && key !== 'city' && key !== 'sub_city')
          .map(([key, value]) => ({ key, label: undefined as string | undefined, value }))
      : schema.fields
          .filter((field) => field.inputType === 'TEXT' && (values[field.key]?.trim() ?? '') !== '')
          .map((field) => ({ key: field.key, label: fieldLabel(field, locale), value: values[field.key] ?? '' }));
  return (
    <View style={{ gap: space[8] }} testID="job-address">
      {lines.map((line) => (
        <View key={line.key}>
          {line.label !== undefined && (
            <AppText variant="caption" color={color.text.secondary}>
              {line.label}
            </AppText>
          )}
          <AppText variant="bodyM">{line.value}</AppText>
        </View>
      ))}
    </View>
  );
}
