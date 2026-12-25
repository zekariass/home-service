// The state of one sign-in, shared by its screens (phone, code, paused): the phone number and
// the code challenge. Held in memory only, for as long as the sign-in screens are open: the phone
// number is personal data and is never stored, logged or put in a route parameter.
import { useNavigation, useRouter } from 'expo-router';
import { createContext, useCallback, useContext, useMemo, useState, type ReactNode } from 'react';

import { useT } from '@/i18n/locale';

import type { OtpChallenge, SignInProblem } from './sign-in-api';

export interface PendingSignIn {
  /** E.164. */
  readonly phoneNumber: string;
  readonly challenge: OtpChallenge;
}

interface SignInFlowValue {
  readonly pending: PendingSignIn | null;
  readonly setPending: (pending: PendingSignIn | null) => void;
  /** Minutes until the paused sign-in may be tried again, from Retry-After; undefined when unknown. */
  readonly pausedMinutes: number | undefined;
  readonly setPausedMinutes: (minutes: number | undefined) => void;
}

const SignInFlowContext = createContext<SignInFlowValue | null>(null);

export function SignInFlowProvider({ children }: { readonly children: ReactNode }) {
  const [pending, setPending] = useState<PendingSignIn | null>(null);
  const [pausedMinutes, setPausedMinutes] = useState<number | undefined>(undefined);
  const value = useMemo(() => ({ pending, setPending, pausedMinutes, setPausedMinutes }), [pending, pausedMinutes]);
  return <SignInFlowContext.Provider value={value}>{children}</SignInFlowContext.Provider>;
}

export function useSignInFlow(): SignInFlowValue {
  const value = useContext(SignInFlowContext);
  if (value === null) {
    throw new Error('useSignInFlow needs a SignInFlowProvider');
  }
  return value;
}

/** Closes the whole sign-in (the app bar's close button): back to where the provider came from. */
export function useCloseSignIn(): () => void {
  const navigation = useNavigation();
  const router = useRouter();
  return useCallback(() => {
    const parent = navigation.getParent();
    if (parent?.canGoBack() === true) {
      parent.goBack();
    } else {
      router.replace('/');
    }
  }, [navigation, router]);
}

/** The words for a sign-in problem, with the error reference for support when there is one. */
export function useProblemText(): (problem: Exclude<SignInProblem, { readonly kind: 'locked' }>) => { readonly text: string; readonly reference?: string } {
  const t = useT('providerSignIn');
  return useCallback(
    (problem) =>
      problem.kind === 'wait'
        ? { text: t(problem.key, { minutes: problem.minutes }) }
        : { text: t(problem.key), reference: problem.reference === undefined ? undefined : t('errors.reference', { reference: problem.reference }) },
    [t],
  );
}
