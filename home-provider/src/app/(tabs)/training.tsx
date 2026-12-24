import { EMPTY_ICON_SCALE, TabPlaceholder } from '@/shell/tab-placeholder';

export default function TrainingTab() {
  return (
    <TabPlaceholder
      titleKey="tabs.training"
      emptyTitleKey="training.empty.title"
      emptyBodyKey="training.empty.body"
      icon="book"
      iconScale={EMPTY_ICON_SCALE}
    />
  );
}
