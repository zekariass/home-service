// Address details (Figma "Customer app / 04 Address / Address details", node 25:1398): one input
// per field of the market's address schema, in its order (markets.yaml `getAddressSchema`; in
// Ethiopia location, city, sub-city, woreda, house number, landmark, building, floor, apartment),
// plus the customer's own label and the default flag. There is never a postcode. The server
// validates against the same schema and answers 422 with a pointer per field, shown next to it.
//
// A new address is saved with an Idempotency-Key bound to the exact body sent with it
// (src/api/idempotency.ts): the client's own retries and a "Save" again with the same values
// after an unknown outcome reuse it, so a poor connection never saves the address twice; changed
// values, or a final answer such as a 422, get a new key.
import { color, space } from '@home-service/design-tokens';
import { Redirect, useRouter } from 'expo-router';
import { useState } from 'react';
import { View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { saveProblemOf } from '@/account/account-errors';
import { attemptFor, outcomeUnknown, type KeyedAttempt } from '@/api/idempotency';
import { useAddressDraft } from '@/account/address-draft';
import { createAddress, deleteAddress, updateAddress, type AddressValues } from '@/account/customer-account';
import { useLocale, useT } from '@/i18n/locale';
import { parseLocation } from '@/location/device-location';
import { cityName, fieldLabel, subCityName, useAddressSchema, useCities, useSubCities, type AddressField } from '@/markets/reference-data';
import { useServices } from '@/services/app-services';
import { useShellPreferences } from '@/shell/shell-preferences';
import { LoadError, OfflineNotice } from '@/shell/states';
import { AppText } from '@/ui/app-text';
import { ActionBar, BackAppBar, Banner, Button, Card, Skeleton } from '@/ui/components';
import { CheckboxRow, FieldMessage, SelectField, TextField } from '@/ui/form';
import { Screen } from '@/ui/screen';

/** The longest label (customer.yaml `AddressLabel`). */
const LABEL_MAX_LENGTH = 40;

/** The values worth sending: trimmed, without empty ones. */
function cleanValues(values: AddressValues): AddressValues {
  return Object.fromEntries(
    Object.entries(values)
      .map(([key, value]) => [key, value?.trim() ?? ''] as const)
      .filter(([, value]) => value.length > 0),
  );
}

export default function AddressFormScreen() {
  const t = useT('mobileAccount');
  const shell = useT('mobileShell');
  const common = useT('common');
  const { locale } = useLocale();
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { authorizedApi, newId } = useServices();
  const { draft, setDraft } = useAddressDraft();
  const schema = useAddressSchema();
  const cities = useCities().state;
  const fields: readonly AddressField[] = schema.state.status === 'ready' ? schema.state.data.fields : [];
  const cityField = fields.find((field) => field.inputType === 'CITY');
  const { cityId } = useShellPreferences();
  // A new address starts in the city the customer chose for the app.
  const values: AddressValues =
    draft === null
      ? {}
      : cityField !== undefined && draft.editing === undefined && (draft.values[cityField.key] ?? '') === '' && cityId !== null
        ? { ...draft.values, [cityField.key]: cityId }
        : draft.values;
  const subCities = useSubCities(cityField === undefined ? undefined : values[cityField.key]).state;
  const [errors, setErrors] = useState<Readonly<Record<string, string>>>({});
  const [message, setMessage] = useState<string | undefined>(undefined);
  const [busy, setBusy] = useState(false);
  const [confirmDelete, setConfirmDelete] = useState(false);

  if (draft === null) {
    return <Redirect href="/account/addresses" />;
  }
  const editing = draft.editing;
  const setValue = (key: string, value: string) => {
    const next = { ...values, [key]: value };
    // A sub-city belongs to its city: choosing another city clears it.
    if (cityField !== undefined && key === cityField.key) {
      for (const field of fields) {
        if (field.inputType === 'SUB_CITY') {
          delete next[field.key];
        }
      }
    }
    setDraft({ ...draft, values: next });
    setErrors(({ [key]: _removed, ...rest }) => rest);
  };

  const validate = (): Record<string, string> => {
    const found: Record<string, string> = {};
    if (draft.label.trim().length === 0) {
      found.label = t('errors.required');
    }
    for (const field of fields) {
      const value = values[field.key]?.trim() ?? '';
      if (field.required && value.length === 0) {
        found[field.key] = t('errors.required');
      } else if (field.inputType === 'LOCATION' && value.length > 0 && parseLocation(value) === undefined) {
        found[field.key] = t('errors.invalidLocation');
      } else if (field.maxLength !== null && value.length > field.maxLength) {
        found[field.key] = t('errors.tooLong');
      }
    }
    return found;
  };

  const save = async () => {
    if (authorizedApi === null || busy) {
      return;
    }
    const found = validate();
    setErrors(found);
    setMessage(undefined);
    if (Object.keys(found).length > 0) {
      setMessage(t('form.errorSummary'));
      return;
    }
    setBusy(true);
    let attempt: KeyedAttempt | undefined;
    try {
      const cleaned = cleanValues(values);
      const label = draft.label.trim();
      if (editing === undefined) {
        const input = { label, values: cleaned, ...(draft.isDefault ? { isDefault: true } : {}) };
        // The key belongs to this exact body: the same values sent again after an unknown
        // outcome reuse it; anything else gets a new one (src/api/idempotency.ts).
        attempt = attemptFor(draft.lastAttempt, input, newId);
        await createAddress(authorizedApi, input, attempt.key);
      } else {
        await updateAddress(authorizedApi, editing.id, {
          lockVersion: editing.lockVersion,
          label,
          values: cleaned,
          ...(draft.isDefault && !editing.isDefault ? { isDefault: true } : {}),
        });
      }
      setDraft(null);
      router.dismissTo('/account/addresses');
    } catch (error) {
      if (attempt !== undefined) {
        const kept = outcomeUnknown(error) ? attempt : undefined;
        setDraft((current) => (current === null ? null : { ...current, lastAttempt: kept }));
      }
      const problem = saveProblemOf(error);
      setErrors(Object.fromEntries(Object.entries(problem.fields).map(([key, messageKey]) => [key, t(messageKey)])));
      setMessage(problem.message === undefined ? undefined : t(problem.message.key, { minutes: problem.message.minutes }));
    } finally {
      setBusy(false);
    }
  };

  const remove = async () => {
    if (authorizedApi === null || editing === undefined || busy) {
      return;
    }
    setBusy(true);
    setMessage(undefined);
    try {
      await deleteAddress(authorizedApi, editing);
      setDraft(null);
      router.dismissTo('/account/addresses');
    } catch (error) {
      const problem = saveProblemOf(error);
      setMessage(problem.message === undefined ? t('errors.saveFailed') : t(problem.message.key, { minutes: problem.message.minutes }));
    } finally {
      setBusy(false);
      setConfirmDelete(false);
    }
  };

  const fieldInput = (field: AddressField) => {
    const label = field.required ? fieldLabel(field, locale) : t('form.optional', { label: fieldLabel(field, locale) });
    const value = values[field.key] ?? '';
    const error = errors[field.key];
    switch (field.inputType) {
      case 'LOCATION': {
        const pin = parseLocation(value);
        return (
          <View key={field.key} style={{ gap: space[8] }}>
            <AppText variant="labelM">{label}</AppText>
            <AppText variant="bodyM" color={color.text.secondary} lang="en" testID="form-pin">
              {pin === undefined ? t('pin.noPin') : t('pin.pinAt', { latitude: pin.latitude.toFixed(6), longitude: pin.longitude.toFixed(6) })}
            </AppText>
            {error !== undefined && <FieldMessage error text={error} />}
            <Button kind="secondary" size="small" icon="pinField" label={t('form.changePin')} onPress={() => router.push('/account/address-pin')} testID="form-change-pin" />
          </View>
        );
      }
      case 'CITY':
        return (
          <SelectField
            key={field.key}
            label={label}
            value={value === '' ? undefined : value}
            placeholder={t('form.chooseCity')}
            options={cities.status === 'ready' ? cities.data.items.map((city) => ({ value: city.id, label: cityName(city, locale) })) : []}
            onChange={(next) => setValue(field.key, next)}
            error={error}
            closeLabel={t('form.close')}
            testID={`form-${field.key}`}
          />
        );
      case 'SUB_CITY': {
        const noCity = cityField !== undefined && (values[cityField.key] ?? '') === '';
        return (
          <View key={field.key} style={{ gap: space[4] }}>
            <SelectField
              label={label}
              value={value === '' ? undefined : value}
              placeholder={t('form.chooseSubCity')}
              options={subCities.status === 'ready' ? subCities.data.items.map((item) => ({ value: item.id, label: subCityName(item, locale) })) : []}
              onChange={(next) => setValue(field.key, next)}
              error={error}
              icon="pinField"
              disabled={noCity}
              closeLabel={t('form.close')}
              testID={`form-${field.key}`}
            />
            {noCity && <FieldMessage text={t('form.chooseCityFirst')} />}
          </View>
        );
      }
      default:
        return (
          <TextField
            key={field.key}
            label={label}
            value={value}
            onChangeText={(next) => setValue(field.key, next)}
            maxLength={field.maxLength ?? undefined}
            error={error}
            testID={`form-${field.key}`}
          />
        );
    }
  };

  return (
    <Screen
      appBar={
        <BackAppBar
          title={editing === undefined ? t('addresses.newTitle') : t('addresses.editTitle')}
          backLabel={shell('actions.back')}
          onBack={() => router.back()}
        />
      }
      footer={
        <ActionBar bottomInset={insets.bottom}>
          <Button label={t('form.save')} onPress={() => void save()} disabled={busy || fields.length === 0} fullWidth testID="address-save" />
        </ActionBar>
      }>
      <OfflineNotice />
      {schema.state.status === 'loading' && <Skeleton height={240} />}
      {schema.state.status === 'error' && <LoadError error={schema.state.error} onRetry={schema.reload} />}
      {fields.length > 0 && (
        <>
          <TextField
            label={t('form.label')}
            value={draft.label}
            onChangeText={(label) => {
              setDraft({ ...draft, label });
              setErrors(({ label: _removed, ...rest }) => rest);
            }}
            helper={t('form.labelHint')}
            error={errors.label}
            maxLength={LABEL_MAX_LENGTH}
            testID="form-label"
          />
          {fields.map(fieldInput)}
          <FieldMessage text={t('form.noPostcode')} />
          {editing?.isDefault !== true && (
            <CheckboxRow label={t('form.makeDefault')} checked={draft.isDefault} onChange={(isDefault) => setDraft({ ...draft, isDefault })} testID="form-default" />
          )}
          {message !== undefined && <Banner tone="danger" icon="alertCircle" title={message} testID="address-message" />}
          {editing !== undefined &&
            (confirmDelete ? (
              <Card>
                <AppText variant="bodyM">{t('addresses.deleteConfirm')}</AppText>
                <Button label={t('addresses.deleteConfirmButton')} onPress={() => void remove()} disabled={busy} fullWidth testID="address-delete-confirm" />
                <Button kind="tertiary" label={common('actions.cancel')} onPress={() => setConfirmDelete(false)} fullWidth />
              </Card>
            ) : (
              <Button kind="tertiary" label={t('addresses.delete')} onPress={() => setConfirmDelete(true)} fullWidth testID="address-delete" />
            ))}
        </>
      )}
    </Screen>
  );
}
