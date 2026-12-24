import { color, space } from '@home-service/design-tokens';
import type { ReactNode } from 'react';
import { ScrollView, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

/** A screen on the canvas colour, below the status bar, with the app bar and scrolling content. */
export function Screen({
  appBar,
  children,
  footer,
  scroll = true,
}: {
  readonly appBar?: ReactNode;
  readonly children: ReactNode;
  /** A sticky action bar. */
  readonly footer?: ReactNode;
  readonly scroll?: boolean;
}) {
  const insets = useSafeAreaInsets();
  const contentStyle = { padding: space[16], gap: space[16], flexGrow: 1 } as const;
  return (
    <View style={{ flex: 1, backgroundColor: color.bg.canvas, paddingTop: insets.top }}>
      {appBar}
      {scroll ? (
        <ScrollView contentContainerStyle={contentStyle} style={{ flex: 1 }}>
          {children}
        </ScrollView>
      ) : (
        <View style={[contentStyle, { flex: 1 }]}>{children}</View>
      )}
      {footer}
    </View>
  );
}

/** Centres an empty state in the space between the app bar and the bottom navigation. */
export function Centered({ children }: { readonly children: ReactNode }) {
  return (
    <View style={{ flex: 1, justifyContent: 'center', alignSelf: 'stretch' }}>
      {children}
    </View>
  );
}
