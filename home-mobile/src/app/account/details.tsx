// Personal details: first and last name and email (customer.yaml, `updateMyCustomerProfile`). The
// phone number is identity's and read-only here, shown masked. Setting, changing or clearing the
// email needs a fresh step-up: the save answers 401 step-up-required, the step-up panel asks for
// a code, and the same change is sent again.
import { space } from '@home-service/design-tokens';
import { useRouter } from 'expo-router';
import { useState } from 'react';
import { View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { saveProblemOf } from '@/account/account-errors';
import { updateProfile, useProfile, type CustomerProfile, type CustomerProfileChanges } from '@/account/customer-account';
import { StepUpPanel } from '@/account/step-up';
import { useT } from '@/i18n/locale';
import { useServices } from '@/services/app-services';
import { isStepUpRequired } from '@/session/authorized-api';
import { LoadError, OfflineNotice } from '@/shell/states';
import { maskPhone } from '@/sign-in/phone';
import { ActionBar, BackAppBar, Banner, Button, Skeleton } from '@/ui/components';
import { TextField } from '@/ui/form';
import { Screen } from '@/ui/screen';

const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

/** The changes the form makes to the profile; undefined when there are none. */
function changesOf(profile: CustomerProfile, form: { firstName: string; lastName: string; email: string }): CustomerProfileChanges | undefined {
  const changes: { -readonly [K in keyof CustomerProfileChanges]: CustomerProfileChanges[K] } = { lockVersion: profile.lockVersion };
  const firstName = form.firstName.trim();
  const lastName = form.lastName.trim();
  const email = form.email.trim();
  if (firstName !== (profile.firstName ?? '') && firstName.length > 0) {
    changes.firstName = firstName;
  }
  if (lastName !== (profile.lastName ?? '')) {
    changes.lastName = lastName.length === 0 ? null : lastName;
  }
  if (email !== (profile.email ?? '')) {
    changes.email = email.length === 0 ? null : email;
  }
  return Object.keys(changes).length > 1 ? changes : undefined;
}

export default function DetailsScreen() {
  const t = useT('mobileAccount');
  const shell = useT('mobileShell');
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { authorizedApi } = useServices();
  const { state, reload } = useProfile();
  const profile = state.status === 'ready' ? state.data : undefined;
  // The customer's edits over the profile as read: the form starts from the profile, and keeps
  // the edits when the profile is read again.
  const [edits, setEdits] = useState<Partial<{ firstName: string; lastName: string; email: string }>>({});
  const form =
    profile === undefined
      ? undefined
      : { firstName: profile.firstName ?? '', lastName: profile.lastName ?? '', email: profile.email ?? '', ...edits };
  const setForm = (next: { firstName: string; lastName: string; email: string }) => setEdits(next);
  const [errors, setErrors] = useState<{ firstName?: string; email?: string }>({});
  const [message, setMessage] = useState<{ readonly tone: 'info' | 'danger'; readonly text: string } | undefined>(undefined);
  const [stepUp, setStepUp] = useState(false);
  const [busy, setBusy] = useState(false);

  const save = async () => {
    if (profile === undefined || form === undefined || authorizedApi === null || busy) {
      return;
    }
    const nextErrors: { firstName?: string; email?: string } = {};
    if (profile.firstName !== undefined && form.firstName.trim().length === 0) {
      nextErrors.firstName = t('details.firstNameRequired');
    }
    if (form.email.trim().length > 0 && !EMAIL.test(form.email.trim())) {
      nextErrors.email = t('details.emailInvalid');
    }
    setErrors(nextErrors);
    setMessage(undefined);
    if (Object.keys(nextErrors).length > 0) {
      return;
    }
    const changes = changesOf(profile, form);
    if (changes === undefined) {
      setMessage({ tone: 'info', text: t('details.nothingChanged') });
      return;
    }
    setBusy(true);
    try {
      await updateProfile(authorizedApi, changes);
      setStepUp(false);
      setMessage({ tone: 'info', text: t('details.saved') });
      reload();
    } catch (error) {
      if (isStepUpRequired(error)) {
        setStepUp(true);
        return;
      }
      const problem = saveProblemOf(error);
      const text = problem.message === undefined ? t('errors.saveFailed') : t(problem.message.key, { minutes: problem.message.minutes });
      setMessage({ tone: 'danger', text });
    } finally {
      setBusy(false);
    }
  };

  return (
    <Screen
      appBar={<BackAppBar title={t('details.title')} backLabel={shell('actions.back')} onBack={() => router.back()} />}
      footer={
        form === undefined || stepUp ? undefined : (
          <ActionBar bottomInset={insets.bottom}>
            <Button label={t('details.save')} onPress={() => void save()} disabled={busy} fullWidth testID="details-save" />
          </ActionBar>
        )
      }>
      <OfflineNotice />
      {state.status === 'error' && <LoadError error={state.error} onRetry={reload} />}
      {state.status === 'loading' && (
        <View style={{ gap: space[16] }}>
          <Skeleton height={48} />
          <Skeleton height={48} />
          <Skeleton height={48} />
        </View>
      )}
      {profile !== undefined && form !== undefined && (
        <>
          <TextField
            label={t('details.firstName')}
            value={form.firstName}
            onChangeText={(firstName) => setForm({ ...form, firstName })}
            error={errors.firstName}
            maxLength={100}
            autoComplete="given-name"
            testID="details-first-name"
          />
          <TextField
            label={t('details.lastName')}
            value={form.lastName}
            onChangeText={(lastName) => setForm({ ...form, lastName })}
            maxLength={100}
            autoComplete="family-name"
            testID="details-last-name"
          />
          <TextField
            label={t('details.email')}
            value={form.email}
            onChangeText={(email) => setForm({ ...form, email })}
            helper={t('details.emailHint')}
            error={errors.email}
            keyboardType="email-address"
            maxLength={254}
            autoComplete="email"
            testID="details-email"
          />
          <TextField label={t('details.phone')} value={maskPhone(profile.phoneNumber)} helper={t('details.phoneHint')} editable={false} testID="details-phone" />
          {stepUp && (
            <StepUpPanel
              onVerified={() => {
                setStepUp(false);
                void save();
              }}
              onCancel={() => setStepUp(false)}
            />
          )}
          {message !== undefined && (
            <Banner tone={message.tone} icon={message.tone === 'danger' ? 'alertCircle' : 'check'} title={message.text} testID="details-message" />
          )}
        </>
      )}
    </Screen>
  );
}
