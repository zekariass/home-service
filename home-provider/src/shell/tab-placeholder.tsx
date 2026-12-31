// A tab root that has no content yet: its title and the empty state the States page draws
// ("Empty: say what will appear"). P1.K1 (jobs), P1.K3 (earnings) and the training and
// schedule tasks replace these with real lists.
import type { MessageKey } from '@home-service/i18n/provider';

import { useT } from '@/i18n/locale';
import { useNetworkStatus } from '@/network/network-status';
import { Banner, EmptyState, RootAppBar } from '@/ui/components';
import type { IconName } from '@/ui/icon';
import { Centered, Screen } from '@/ui/screen';

type ShellKey = MessageKey<'providerShell'>;

export function OfflineBanner() {
  const t = useT('providerShell');
  return <Banner tone="inverse" icon="wifiOff" title={t('offline.title')} body={t('offline.body')} />;
}

export function TabPlaceholder({
  titleKey,
  emptyTitleKey,
  emptyBodyKey,
  icon,
  iconScale,
}: {
  readonly titleKey: ShellKey;
  readonly emptyTitleKey: ShellKey;
  readonly emptyBodyKey: ShellKey;
  readonly icon: IconName;
  readonly iconScale?: number;
}) {
  const t = useT('providerShell');
  const offline = useNetworkStatus() === 'offline';
  return (
    <Screen appBar={<RootAppBar title={t(titleKey)} />}>
      {offline && <OfflineBanner />}
      <Centered>
        <EmptyState icon={icon} iconScale={iconScale} title={t(emptyTitleKey)} body={t(emptyBodyKey)} />
      </Centered>
    </Screen>
  );
}

/** The 32 px empty-state icon, drawn from a 22 px navigation icon (see Icon `scale`). */
export const EMPTY_ICON_SCALE = 32 / 22;
