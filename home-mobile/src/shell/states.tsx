// The shared states of the States page ("States · customer app"): offline with saved data,
// could not load, empty, signed out, and the loading skeleton. Every screen uses these, so the
// wording and layout stay the same everywhere.
import { space } from '@home-service/design-tokens';
import type { MessageKey } from '@home-service/i18n/mobile';
import { useRouter } from 'expo-router';
import type { ReactNode } from 'react';
import { View } from 'react-native';

import { ApiError } from '@/api/client';
import { ApiNotConfiguredError } from '@/cache/cached-resource';
import { useT } from '@/i18n/locale';
import { useNetworkStatus } from '@/network/network-status';
import { useServices } from '@/services/app-services';
import { Banner, Button, Card, EmptyState, ErrorState, Skeleton } from '@/ui/components';
import { EMPTY_ICON_SCALE, type IconName } from '@/ui/icon';
import { componentSize } from '@/ui/metrics';
import { Centered } from '@/ui/screen';

type ShellKey = MessageKey<'mobileShell'>;

/** "Offline · cached data": saved content stays readable, and the banner says why it may be old. */
export function OfflineBanner() {
  const t = useT('mobileShell');
  return <Banner tone="inverse" icon="wifiOff" title={t('offline.title')} body={t('offline.body')} testID="offline-banner" />;
}

/** The offline banner, only while the device is offline. */
export function OfflineNotice() {
  return useNetworkStatus() === 'offline' ? <OfflineBanner /> : null;
}

/** "Error · could not load": plain words, a retry, and the request's reference for support. */
export function LoadError({ error, onRetry }: { readonly error: unknown; readonly onRetry: () => void }) {
  const t = useT('mobileShell');
  const common = useT('common');
  const { isDevelopment } = useServices();
  const notConfigured = error instanceof ApiNotConfiguredError;
  const reference = error instanceof ApiError ? error.correlationId : undefined;
  // Customers never see environment variable names; only a development build says what to set.
  const detail = notConfigured
    ? isDevelopment
      ? t('error.notConfiguredDetail')
      : undefined
    : reference === undefined
      ? undefined
      : t('error.reference', { reference });
  return (
    <ErrorState
      title={t('error.title')}
      body={notConfigured ? t('error.notConfigured') : t('error.body')}
      retryLabel={common('actions.retry')}
      onRetry={notConfigured ? undefined : onRetry}
      reference={detail}
    />
  );
}

/** "Empty": say what will appear, centred, with the next step when there is one. */
export function CenteredEmpty({
  icon,
  titleKey,
  bodyKey,
  action,
}: {
  readonly icon: IconName;
  readonly titleKey: ShellKey;
  readonly bodyKey: ShellKey;
  readonly action?: ReactNode;
}) {
  const t = useT('mobileShell');
  return (
    <Centered>
      <EmptyState
        icon={icon}
        iconScale={icon === 'calendarLarge' ? undefined : EMPTY_ICON_SCALE}
        title={t(titleKey)}
        body={t(bodyKey)}
        action={action}
      />
    </Centered>
  );
}

/** A tab that needs an account, signed out: say what signing in shows, and offer it. */
export function SignedOutState({ icon, bodyKey }: { readonly icon: IconName; readonly bodyKey: ShellKey }) {
  const t = useT('mobileShell');
  const router = useRouter();
  return (
    <CenteredEmpty
      icon={icon}
      titleKey="signedOut.title"
      bodyKey={bodyKey}
      action={<Button label={t('actions.signIn')} onPress={() => router.push('/sign-in')} testID="signed-out-sign-in" />}
    />
  );
}

/** "Loading skeleton · home": the shape of the category tiles and cards, never a blank screen. */
export function HomeSkeleton() {
  const common = useT('common');
  const tile = (
    <View style={{ flex: 1 }}>
      <Card>
        <Skeleton height={componentSize.skeletonCircle} circle />
        <Skeleton height={componentSize.skeletonCaption} />
      </Card>
    </View>
  );
  const card = (
    <Card>
      <Skeleton height={componentSize.skeletonLine} />
      <Skeleton height={componentSize.skeletonCaption} width="55%" />
      <Skeleton height={componentSize.skeletonCaption} width="37%" />
    </Card>
  );
  return (
    <View
      testID="loading-skeleton"
      accessibilityRole="progressbar"
      accessibilityLabel={common('status.loading')}
      accessibilityState={{ busy: true }}
      style={{ gap: space[12] }}>
      <Skeleton height={componentSize.skeletonTitle} />
      <Skeleton height={componentSize.skeletonSubtitle} width="61%" />
      <View style={{ flexDirection: 'row', gap: space[12] }}>
        {tile}
        {tile}
        {tile}
      </View>
      {card}
      {card}
    </View>
  );
}
