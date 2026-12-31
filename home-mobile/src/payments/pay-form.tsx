// Choosing how to pay (Figma "11 Checkout / Choose method" 27:1836, "Payment method row" 15:629),
// and the same request shown again, read-only, while its Idempotency-Key is kept (model.ts
// failedPayState): after a lost answer, a 5xx or a request still being handled, and after the
// earlier-payment warning, whose "Send a new request anyway" is the customer's acknowledgement.
// Nothing here is sent by itself: every request follows a press.
import { color, radius, size, space } from '@home-service/design-tokens';
import { View, Pressable } from 'react-native';

import { formatMoney } from '@/format/money';
import { useLocale, useT } from '@/i18n/locale';
import { AppText } from '@/ui/app-text';
import { Banner, Button, Card } from '@/ui/components';
import { PhoneInput } from '@/ui/form';
import { Icon } from '@/ui/icon';
import { componentSize } from '@/ui/metrics';

import { groupMethods, maskedPhoneEnding, methodInitials, methodName, methodNameOf, retryMinutes, type PayState } from './model';
import type { Checkout, MoneyAmount, PaymentMethod } from './payments-api';

type T = ReturnType<typeof useT<'mobilePayments'>>;

/** The error notice's text: the API's problem details are never shown, only the reference. */
export function errorText(t: T, state: Pick<PayState, 'error' | 'retryAfterSeconds'>): string | null {
  switch (state.error) {
    case null:
    case 'earlierAwaiting':
    case 'amountChanged':
    case 'inProgress':
    case 'stateChanged':
    case 'attemptsExhausted':
      return null;
    case 'gatewayUnavailable':
      return state.retryAfterSeconds === null ? t('errors.gatewayUnavailable') : t('errors.gatewayUnavailableRetry', { seconds: Math.ceil(state.retryAfterSeconds) });
    case 'tooManyRequests': {
      const minutes = retryMinutes(state.retryAfterSeconds);
      return minutes === null ? t('errors.tooManyRequests') : t('errors.tooManyRequestsRetry', { minutes });
    }
    default:
      return t(`errors.${state.error}`);
  }
}

/** Figma "Checkout / Choose method": the amount to pay, on the brand-subtle card. */
export function AmountCard({ checkout, amount, dueText }: { readonly checkout: Checkout; readonly amount: MoneyAmount; readonly dueText: string | null }) {
  const t = useT('mobilePayments');
  const number = checkout.invoice.number;
  const line =
    number === undefined
      ? dueText === null
        ? t('invoiceNoNumber')
        : t('invoiceNoNumberDue', { date: dueText })
      : dueText === null
        ? t('invoice', { number })
        : t('invoiceDue', { number, date: dueText });
  return (
    <Card tone="brand">
      <View style={{ gap: space[4] }}>
        <AppText variant="labelM" color={color.text.brand}>
          {t('amountToPay')}
        </AppText>
        <AppText variant="titleL" accessibilityRole="header" testID="checkout-amount">
          {formatMoney(amount)}
        </AppText>
        <AppText variant="bodyS" color={color.text.secondary}>
          {line}
        </AppText>
      </View>
    </Card>
  );
}

/** Figma "Payment method row" (15:629): the logo slot, the name, how it is paid, and the radio. */
function MethodRow({ method, selected, onPress }: { readonly method: PaymentMethod; readonly selected: boolean; readonly onPress: () => void }) {
  const t = useT('mobilePayments');
  const shell = useT('mobileShell');
  const { locale } = useLocale();
  const name = methodName(locale, method);
  const hint = method.customerAction === 'APPROVE_ON_PHONE' ? t('pay.approveOnPhoneHint') : t('pay.redirectHint');
  return (
    <Pressable
      testID={`method-${method.code}`}
      accessibilityRole="radio"
      accessibilityState={{ selected, checked: selected }}
      accessibilityLabel={shell('a11y.titleWithSubtitle', { title: name, subtitle: hint })}
      onPress={onPress}
      style={{
        flexDirection: 'row',
        alignItems: 'center',
        gap: space[12],
        minHeight: componentSize.methodRowMinHeight,
        paddingHorizontal: space[16],
        paddingVertical: space[12],
        borderRadius: radius.md,
        borderWidth: selected ? componentSize.emphasisBorder : 1,
        borderColor: selected ? color.border.brand : color.border.default,
        backgroundColor: selected ? color.bg.brandSubtle : color.bg.surface,
        alignSelf: 'stretch',
      }}>
      <View
        style={{
          width: componentSize.methodLogo,
          height: componentSize.methodLogo,
          borderRadius: radius.sm,
          backgroundColor: color.bg.subtle,
          alignItems: 'center',
          justifyContent: 'center',
        }}>
        <AppText variant="labelS" color={color.text.secondary}>
          {methodInitials(name)}
        </AppText>
      </View>
      <View style={{ flex: 1, gap: space[2] }}>
        <AppText variant="labelL">{name}</AppText>
        <AppText variant="bodyS" color={color.text.secondary}>
          {hint}
        </AppText>
      </View>
      {selected ? (
        <View
          style={{ width: size.iconLg, height: size.iconLg, borderRadius: radius.full, backgroundColor: color.bg.brand, alignItems: 'center', justifyContent: 'center' }}>
          <Icon name="check" tint={color.icon.onBrand} />
        </View>
      ) : (
        <View style={{ width: size.iconLg, height: size.iconLg, borderRadius: radius.full, borderWidth: 1.5, borderColor: color.border.strong, backgroundColor: color.bg.surface }} />
      )}
    </Pressable>
  );
}

/** A request's error, as a notice with the reference for support. */
export function PayErrorNotice({ state }: { readonly state: PayState }) {
  const t = useT('mobilePayments');
  const text = errorText(t, state);
  if (text === null || (state.error === 'invalid' && (state.fieldErrors.method !== undefined || state.fieldErrors.phone !== undefined))) {
    return null;
  }
  return (
    <Banner
      tone="danger"
      icon="alertCircleSmall"
      title={text}
      body={state.reference === null ? undefined : t('errors.reference', { reference: state.reference })}
      testID="pay-error"
    />
  );
}

export function SecureNote() {
  const t = useT('mobilePayments');
  return (
    <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'center', gap: space[4], alignSelf: 'stretch' }}>
      <Icon name="lockSmall" tint={color.icon.secondary} />
      <AppText variant="caption" color={color.text.secondary}>
        {t('pay.secure')}
      </AppText>
    </View>
  );
}

/** The methods, grouped, the phone number for a method that prompts one, and "Pay". */
export function PayForm({
  checkout,
  amount,
  state,
  selected,
  onSelect,
  phone,
  onPhoneChange,
  callingCode,
  sending,
  onSubmit,
}: {
  readonly checkout: Checkout;
  readonly amount: MoneyAmount;
  readonly state: PayState;
  readonly selected: string | undefined;
  readonly onSelect: (code: string) => void;
  readonly phone: string;
  readonly onPhoneChange: (value: string) => void;
  readonly callingCode: string | undefined;
  readonly sending: boolean;
  readonly onSubmit: () => void;
}) {
  const t = useT('mobilePayments');
  const method = checkout.methods.find((candidate) => candidate.code === selected);
  return (
    <View style={{ gap: space[16], alignSelf: 'stretch' }}>
      <PayErrorNotice state={state} />
      <AppText variant="titleS" accessibilityRole="header">
        {t('pay.chooseMethod')}
      </AppText>
      <View accessibilityRole="radiogroup" style={{ gap: space[16] }}>
        {groupMethods(checkout.methods).map((group) => (
          <View key={group.group} style={{ gap: space[8] }}>
            <AppText variant="labelM" color={color.text.secondary}>
              {t(`group.${group.group}`)}
            </AppText>
            {group.methods.map((item) => (
              <MethodRow key={item.code} method={item} selected={item.code === selected} onPress={() => onSelect(item.code)} />
            ))}
          </View>
        ))}
      </View>
      {state.fieldErrors.method !== undefined && (
        <AppText variant="bodyS" color={color.text.danger} accessibilityRole="alert" testID="method-error">
          {t(`fields.${state.fieldErrors.method}`)}
        </AppText>
      )}
      {method?.requiresPhoneNumber === true && callingCode !== undefined && (
        <PhoneInput
          label={t('pay.phone')}
          callingCode={`+${callingCode}`}
          callingCodeLabel={t('pay.callingCode', { code: `+${callingCode}` })}
          value={phone}
          onChangeText={onPhoneChange}
          helper={t('pay.phoneHint')}
          error={state.fieldErrors.phone === undefined ? undefined : t(`fields.${state.fieldErrors.phone}`)}
          onSubmit={onSubmit}
          testID="pay-phone"
        />
      )}
      <Button label={sending ? t('pay.sending') : t('pay.submit', { amount: formatMoney(amount) })} onPress={onSubmit} disabled={sending} fullWidth testID="pay-submit" />
      <SecureNote />
    </View>
  );
}

/**
 * The request sent, shown again unchanged, to be resent with the same key. After the earlier-
 * payment warning, the primary button is the acknowledgement ("Send a new request anyway"); the
 * flag is in the locked request, and nothing resends it without that press.
 */
export function LockedRequest({
  state,
  methods,
  sending,
  onResend,
  onRestart,
}: {
  readonly state: PayState & { readonly locked: NonNullable<PayState['locked']> };
  readonly methods: readonly PaymentMethod[];
  readonly sending: boolean;
  readonly onResend: () => void;
  /** Null hides "Start again": while the key is uncertain only an answer for it settles it. */
  readonly onRestart: (() => void) | null;
}) {
  const t = useT('mobilePayments');
  const { locale } = useLocale();
  const { input } = state.locked;
  // The amount as it was sent, never the checkout's newer one: this is that request, unchanged.
  const amount = input.expectedAmount;
  const method = methodNameOf(locale, input.method, methods);
  const digits = maskedPhoneEnding(input.phoneNumber);
  const earlier = state.error === 'earlierAwaiting';
  return (
    <View style={{ gap: space[16], alignSelf: 'stretch' }} testID="pay-locked">
      {earlier ? (
        <View accessibilityRole="alert" testID="earlier-warning" style={{ gap: space[8], padding: space[16], borderRadius: radius.md, backgroundColor: color.bg.warningSubtle }}>
          <AppText variant="labelL">{t('earlier.title')}</AppText>
          <AppText variant="bodyM">{t('earlier.body')}</AppText>
          {state.earlierAttempts.map((attempt, index) => (
            <AppText key={`${attempt.method}-${index}`} variant="bodyM" testID="earlier-attempt">
              {t(attempt.channel === 'PAYMENT_LINK' ? 'earlier.fromLink' : 'earlier.fromAccount', { method: methodNameOf(locale, attempt.method, methods) })}
            </AppText>
          ))}
          <AppText variant="labelM">{t('earlier.twice')}</AppText>
        </View>
      ) : (
        <PayErrorNotice state={state} />
      )}
      <Card>
        <AppText variant="labelL">{t('locked.title')}</AppText>
        <AppText variant="bodyM" testID="locked-summary">
          {digits === null ? t('locked.summary', { amount: formatMoney(amount), method }) : t('locked.withPhone', { amount: formatMoney(amount), method, digits })}
        </AppText>
      </Card>
      <Button
        label={sending ? t('pay.sending') : earlier ? t('earlier.sendAnyway') : t('locked.retry')}
        onPress={onResend}
        disabled={sending}
        fullWidth
        testID={earlier ? 'earlier-send-anyway' : 'locked-retry'}
      />
      {onRestart !== null && (
        <Button
          kind="tertiary"
          label={earlier ? t('earlier.goBack') : t('locked.startAgain')}
          onPress={onRestart}
          disabled={sending}
          fullWidth
          testID={earlier ? 'earlier-go-back' : 'locked-start-again'}
        />
      )}
      <SecureNote />
    </View>
  );
}
