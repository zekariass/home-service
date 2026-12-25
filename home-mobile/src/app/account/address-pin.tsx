// The address pin (Figma "Customer app / 04 Address / Map pin", node 25:1326): the value of the
// market schema's first LOCATION field (`location` in Ethiopia), `latitude,longitude`.
//
// No map yet. A map needs a native map library and a tile provider; which provider, at what cost
// and under which terms is not decided (OPEN-QUESTION, P1.M1: the map tile provider). Until
// then the pin is set with the phone's position ("Use my location", expo-location, asked only
// when tapped) or by entering its coordinates, as the website does (P1.W1). Not built from the
// frame either: the place search (no geocoder is chosen, Design D4) and the booking step progress.
import { color, radius, space } from '@home-service/design-tokens';
import { Redirect, useRouter } from 'expo-router';
import { useState } from 'react';
import { View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { useAddressDraft } from '@/account/address-draft';
import { useT } from '@/i18n/locale';
import { formatLocation, parseLocation, validCoordinates } from '@/location/device-location';
import { useAddressSchema } from '@/markets/reference-data';
import { useServices } from '@/services/app-services';
import { LoadError } from '@/shell/states';
import { AppText } from '@/ui/app-text';
import { ActionBar, BackAppBar, Banner, Button, Skeleton } from '@/ui/components';
import { TextField } from '@/ui/form';
import { Icon } from '@/ui/icon';
import { componentSize } from '@/ui/metrics';
import { Screen } from '@/ui/screen';

/** A coordinate as the customer types it: digits, one point, a leading minus; a comma reads as a point. */
function parseCoordinate(text: string): number {
  const normal = text.trim().replace(',', '.');
  return /^-?\d+(\.\d+)?$/.test(normal) ? Number(normal) : Number.NaN;
}

export default function AddressPinScreen() {
  const t = useT('mobileAccount');
  const shell = useT('mobileShell');
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { location } = useServices();
  const { draft, setDraft } = useAddressDraft();
  const schema = useAddressSchema();
  const locationKey = schema.state.status === 'ready' ? schema.state.data.fields.find((field) => field.inputType === 'LOCATION')?.key : undefined;
  // Typed values; undefined until the customer types, so the pin being edited shows, even when
  // the schema arrives after the screen opened.
  const [typedLatitude, setLatitude] = useState<string | undefined>(undefined);
  const [typedLongitude, setLongitude] = useState<string | undefined>(undefined);
  const stored = draft === null || locationKey === undefined ? undefined : parseLocation(draft.values[locationKey]);
  const latitude = typedLatitude ?? (stored === undefined ? '' : String(stored.latitude));
  const longitude = typedLongitude ?? (stored === undefined ? '' : String(stored.longitude));
  const [notice, setNotice] = useState<{ readonly tone: 'info' | 'danger'; readonly text: string } | undefined>(undefined);
  const [error, setError] = useState<string | undefined>(undefined);
  const [locating, setLocating] = useState(false);

  if (draft === null) {
    return <Redirect href="/account/addresses" />;
  }
  const lat = parseCoordinate(latitude);
  const lng = parseCoordinate(longitude);
  const pinned = validCoordinates(lat, lng);

  const locate = async () => {
    setLocating(true);
    setNotice(undefined);
    setError(undefined);
    const result = await location.locate();
    setLocating(false);
    if (result.status === 'located') {
      setLatitude(result.coordinates.latitude.toFixed(6));
      setLongitude(result.coordinates.longitude.toFixed(6));
      setNotice({ tone: 'info', text: t('pin.located') });
    } else {
      setNotice({ tone: 'danger', text: result.status === 'denied' ? t('pin.denied') : t('pin.unavailable') });
    }
  };

  const confirm = () => {
    if (locationKey === undefined) {
      return;
    }
    if (!pinned) {
      setError(t('errors.invalidLocation'));
      return;
    }
    setDraft({ ...draft, values: { ...draft.values, [locationKey]: formatLocation({ latitude: lat, longitude: lng }) } });
    // Editing: back to the details. Adding: on to them.
    if (draft.editing !== undefined) {
      router.back();
    } else {
      router.push('/account/address-form');
    }
  };

  return (
    <Screen
      appBar={<BackAppBar title={t('pin.title')} backLabel={shell('actions.back')} onBack={() => router.back()} />}
      footer={
        <ActionBar bottomInset={insets.bottom}>
          <Button label={t('pin.confirm')} onPress={confirm} disabled={locationKey === undefined} fullWidth testID="pin-confirm" />
        </ActionBar>
      }>
      {schema.state.status === 'loading' && <Skeleton height={componentSize.illustrationHeight} />}
      {schema.state.status === 'error' && <LoadError error={schema.state.error} onRetry={schema.reload} />}
      {schema.state.status === 'ready' && (
        <>
          <View
            style={{
              minHeight: componentSize.illustrationHeight,
              borderRadius: radius.lg,
              backgroundColor: color.bg.brandSubtle,
              alignItems: 'center',
              justifyContent: 'center',
              gap: space[12],
              padding: space[16],
            }}>
            <Icon name="pinMap" tint={color.icon.brand} />
            <AppText variant="labelM" align="center" testID="pin-status" lang="en">
              {pinned ? t('pin.pinAt', { latitude: lat.toFixed(6), longitude: lng.toFixed(6) }) : t('pin.noPin')}
            </AppText>
            <Button
              kind="secondary"
              size="small"
              icon="navigation"
              label={locating ? t('pin.locating') : t('pin.useLocation')}
              onPress={() => void locate()}
              disabled={locating}
              testID="pin-use-location"
            />
          </View>
          <AppText variant="bodyM" color={color.text.secondary}>
            {t('pin.hint')}
          </AppText>
          {notice !== undefined && <Banner tone={notice.tone} icon={notice.tone === 'danger' ? 'alertCircle' : 'check'} title={notice.text} testID="pin-notice" />}
          <TextField
            label={t('pin.latitude')}
            value={latitude}
            onChangeText={(value) => {
              setLatitude(value);
              setError(undefined);
            }}
            keyboardType="numbers-and-punctuation"
            maxLength={12}
            error={error}
            testID="pin-latitude"
          />
          <TextField
            label={t('pin.longitude')}
            value={longitude}
            onChangeText={(value) => {
              setLongitude(value);
              setError(undefined);
            }}
            keyboardType="numbers-and-punctuation"
            maxLength={13}
            error={error}
            testID="pin-longitude"
          />
        </>
      )}
    </Screen>
  );
}
