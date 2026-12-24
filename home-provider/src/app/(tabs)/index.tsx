import { EMPTY_ICON_SCALE, TabPlaceholder } from '@/shell/tab-placeholder';

export default function JobsTab() {
  return (
    <TabPlaceholder
      titleKey="tabs.jobs"
      emptyTitleKey="jobs.empty.title"
      emptyBodyKey="jobs.empty.body"
      icon="briefcase"
      iconScale={EMPTY_ICON_SCALE}
    />
  );
}
