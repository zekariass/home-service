// Sign-in paused after too many wrong codes or tries (the customer pattern, Figma "Customer app /
// 01 Sign-in / Locked out", node 23:300). The wait is the server's Retry-After, in whole minutes.
//
// Not built from the frame: the "Call support" button. No support number is configured for the
// market yet (OPEN-QUESTION, P1.M1 and P1.K1: the call-centre number, Design §6.8), so the help card says
// support can help without a number to call.
import { color, radius, space } from '@home-service/design-tokens';
import { useRouter } from 'expo-router';
import { View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { useT } from '@/i18n/locale';
import { useCloseSignIn, useSignInFlow } from '@/sign-in/sign-in-flow';
import { AppText } from '@/ui/app-text';
import { ActionBar, BackAppBar, Banner, Button } from '@/ui/components';
import { Icon } from '@/ui/icon';
import { componentSize } from '@/ui/metrics';
import { Screen } from '@/ui/screen';

export default function PausedScreen() {
  const t = useT('providerSignIn');
  const shell = useT('providerShell');
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const close = useCloseSignIn();
  const { pausedMinutes, setPending } = useSignInFlow();
  const backToStart = () => {
    setPending(null);
    router.dismissTo('/sign-in');
  };
  return (
    <Screen
      appBar={<BackAppBar title={t('locked.appBar')} backLabel={shell('actions.back')} onBack={backToStart} close={{ label: t('close'), onPress: close }} />}
      footer={
        <ActionBar bottomInset={insets.bottom}>
          <Button kind="tertiary" label={t('locked.back')} onPress={backToStart} fullWidth testID="paused-back" />
        </ActionBar>
      }>
      <View
        accessibilityElementsHidden
        importantForAccessibility="no-hide-descendants"
        style={{
          height: componentSize.illustrationHeight,
          borderRadius: radius.lg,
          backgroundColor: color.bg.warningSubtle,
          alignItems: 'center',
          justifyContent: 'center',
        }}>
        <Icon name="lock" tint={color.icon.brand} />
      </View>
      <AppText variant="titleL" accessibilityRole="header" testID="paused-title">
        {t('locked.title')}
      </AppText>
      <AppText variant="bodyM" color={color.text.secondary} testID="paused-body">
        {pausedMinutes === undefined ? t('locked.bodyLater') : t('locked.body', { minutes: pausedMinutes })}
      </AppText>
      <View style={{ gap: space[8] }}>
        <Banner tone="info" icon="info" title={t('locked.helpTitle')} body={t('locked.helpBody')} />
      </View>
    </Screen>
  );
}
