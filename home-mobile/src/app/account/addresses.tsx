// Saved addresses (Figma "Customer app / 04 Address / Saved addresses", node 25:1548, outside the
// booking flow: without its step progress). Each row shows the label, the area and the first
// detail, from the market's address schema; tapping it edits the address. The list reloads each
// time the screen comes back into view, after an address was added, changed or deleted.
import { color, space } from '@home-service/design-tokens';
import { useFocusEffect, useRouter } from 'expo-router';
import { useCallback, useRef } from 'react';
import { View } from 'react-native';

import { draftOf, newDraft, useAddressDraft } from '@/account/address-draft';
import { addressSummary } from '@/account/address-summary';
import { useAddresses, type SavedAddress } from '@/account/customer-account';
import { useLocale, useT } from '@/i18n/locale';
import { useAddressSchema, useCities, useSubCities } from '@/markets/reference-data';
import { useServices } from '@/services/app-services';
import { LoadError, OfflineNotice } from '@/shell/states';
import { AppText } from '@/ui/app-text';
import { BackAppBar, Button, EmptyState, Skeleton } from '@/ui/components';
import { ListItem } from '@/ui/form';
import { Screen } from '@/ui/screen';

function AddressRow({ address, onPress }: { readonly address: SavedAddress; readonly onPress: () => void }) {
  const t = useT('mobileAccount');
  const { locale } = useLocale();
  const schema = useAddressSchema().state;
  const cities = useCities().state;
  const cityField = schema.status === 'ready' ? schema.data.fields.find((field) => field.inputType === 'CITY') : undefined;
  const subCities = useSubCities(cityField === undefined ? undefined : address.values[cityField.key]).state;
  const summary = addressSummary(address, {
    schema: schema.status === 'ready' ? schema.data : undefined,
    cities: cities.status === 'ready' ? cities.data.items : [],
    subCities: subCities.status === 'ready' ? subCities.data.items : [],
    locale,
    join: (area, detail) => t('addresses.summary', { area, landmark: detail }),
  });
  return (
    <ListItem
      icon="home"
      title={address.label}
      subtitle={summary}
      accessibilityLabel={t('addresses.edit', { label: address.label })}
      onPress={onPress}
      trailing={
        <View style={{ alignItems: 'flex-end', gap: space[2] }}>
          {address.isDefault && (
            <AppText variant="labelS" color={color.text.brand}>
              {t('addresses.default')}
            </AppText>
          )}
          {!address.coverage.covered && (
            <AppText variant="labelS" color={color.text.warning}>
              {t('addresses.notCovered')}
            </AppText>
          )}
        </View>
      }
      testID={`address-${address.id}`}
    />
  );
}

export default function AddressesScreen() {
  const t = useT('mobileAccount');
  const shell = useT('mobileShell');
  const router = useRouter();
  const { newId } = useServices();
  const { setDraft } = useAddressDraft();
  const { state, reload } = useAddresses();

  const appeared = useRef(false);
  useFocusEffect(
    useCallback(() => {
      if (appeared.current) {
        reload();
      }
      appeared.current = true;
    }, [reload]),
  );

  const add = () => {
    // The details form starts it in the app's city.
    setDraft(newDraft(newId()));
    router.push('/account/address-pin');
  };
  const edit = (address: SavedAddress) => {
    setDraft(draftOf(address, newId()));
    router.push('/account/address-form');
  };
  const addButton = <Button kind="secondary" icon="plus" label={t('addresses.add')} onPress={add} fullWidth testID="address-add" />;

  return (
    <Screen appBar={<BackAppBar title={t('addresses.title')} backLabel={shell('actions.back')} onBack={() => router.back()} />}>
      <OfflineNotice />
      {state.status === 'loading' && (
        <View style={{ gap: space[8] }}>
          <Skeleton height={64} />
          <Skeleton height={64} />
        </View>
      )}
      {state.status === 'error' && <LoadError error={state.error} onRetry={reload} />}
      {state.status === 'ready' &&
        (state.data.items.length === 0 ? (
          <EmptyState icon="pinLarge" title={t('addresses.emptyTitle')} body={t('addresses.emptyBody')} action={addButton} />
        ) : (
          <>
            <View style={{ gap: space[8] }} testID="address-list">
              {state.data.items.map((address) => (
                <AddressRow key={address.id} address={address} onPress={() => edit(address)} />
              ))}
            </View>
            {addButton}
          </>
        ))}
      {state.status === 'ready' && state.fromCache && state.refreshError !== undefined && (
        <AppText variant="bodyS" color={color.text.secondary}>
          {shell('offline.body')}
        </AppText>
      )}
    </Screen>
  );
}
