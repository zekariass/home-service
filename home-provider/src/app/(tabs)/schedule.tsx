import { TabPlaceholder } from '@/shell/tab-placeholder';

export default function ScheduleTab() {
  return (
    <TabPlaceholder
      titleKey="tabs.schedule"
      emptyTitleKey="schedule.empty.title"
      emptyBodyKey="schedule.empty.body"
      icon="calendarLarge"
    />
  );
}
