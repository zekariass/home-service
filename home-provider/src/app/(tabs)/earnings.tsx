import { EMPTY_ICON_SCALE, TabPlaceholder } from '@/shell/tab-placeholder';

export default function EarningsTab() {
  return (
    <TabPlaceholder
      titleKey="tabs.earnings"
      emptyTitleKey="earnings.empty.title"
      emptyBodyKey="earnings.empty.body"
      icon="wallet"
      iconScale={EMPTY_ICON_SCALE}
    />
  );
}
