"use server";

import { isLocale, type Locale } from "@home-service/i18n/website";
import { redirect } from "next/navigation";

import { requestSignInChallenge, verifySignInChallenge } from "@/lib/api/sign-in";
import { DEFAULT_LOCALE } from "@/lib/i18n/locale";
import { toE164 } from "@/lib/market/market";
import { getMarketContext } from "@/lib/market/server";
import { sessionFromTokens, type SignInState } from "@/lib/session/cookies";
import { apiConnection, clearSignInState, getSignInState, saveSession, saveSignInState, sessionsConfigured } from "@/lib/session/server";

import { challengeFailure, IDLE, normalizeCode, returnPath, verificationFailure, type SignInFormState } from "./outcome";
import { sameOriginAction } from "@/lib/security/server-action";

/*
 * Phone sign-in (identity.yaml, P0.12): send a code, verify it, start the session. The tokens stay
 * on this server, sealed in the httpOnly session cookie; the browser gets neither token. The phone
 * number is sealed in the sign-in cookie between the two steps and never logged.
 */

function text(formData: FormData, name: string): string {
  const value = formData.get(name);
  return typeof value === "string" ? value : "";
}

function localeOf(formData: FormData): Locale {
  const locale = formData.get("locale");
  return isLocale(locale) ? locale : DEFAULT_LOCALE;
}

function stateFrom(challenge: { challengeId: string; codeLength: number; expiresAt: string; resendAvailableAt: string }, phoneNumber: string, market: string, next: string): SignInState {
  return {
    challengeId: challenge.challengeId,
    phoneNumber,
    market,
    codeLength: challenge.codeLength,
    expiresAt: Date.parse(challenge.expiresAt),
    resendAvailableAt: Date.parse(challenge.resendAvailableAt),
    next,
  };
}

/** Step 1: send a code to the phone number, in the visitor's market. */
export const requestCode = sameOriginAction(async function requestCode(_previous: SignInFormState, formData: FormData): Promise<SignInFormState> {
  const locale = localeOf(formData);
  const phone = text(formData, "phone").slice(0, 40);
  const next = returnPath(formData.get("next"), locale);
  const connection = apiConnection();
  const { code: market } = await getMarketContext();
  if (connection === null || market === null || !(await sessionsConfigured())) return { ...IDLE, phone, error: "notConfigured" };

  const phoneNumber = toE164(phone, market);
  if (phoneNumber === null) return { ...IDLE, phone, error: "phoneInvalid" };

  const result = await requestSignInChallenge(connection, market, { phoneNumber, accountType: "CUSTOMER", language: locale });
  if (!result.ok) return challengeFailure(result.problem, phone);
  if (!(await saveSignInState(stateFrom(result.data, phoneNumber, market, next)))) return { ...IDLE, phone, error: "notConfigured" };
  redirect(`/${locale}/sign-in/code`);
});

/** Step 2: verify the code; on success the session starts and the customer goes where they were going. */
export const verifyCode = sameOriginAction(async function verifyCode(_previous: SignInFormState, formData: FormData): Promise<SignInFormState> {
  const locale = localeOf(formData);
  const state = await getSignInState();
  const connection = apiConnection();
  if (state === null) redirect(`/${locale}/sign-in?expired=1`);
  if (connection === null) return { ...IDLE, error: "notConfigured" };

  const code = normalizeCode(text(formData, "code"), state.codeLength);
  if (code === null) return { ...IDLE, error: "codeFormat" };

  // The session is bound to this browser: a new random device ID per sign-in, kept in the session.
  const deviceId = crypto.randomUUID();
  const result = await verifySignInChallenge(connection, state.market, { challengeId: state.challengeId, code, deviceId });
  if (!result.ok) {
    const failure = verificationFailure(result.problem);
    if (failure.kind === "form") return failure.state;
    await clearSignInState();
    redirect(`/${locale}/sign-in/locked${failure.minutes === null ? "" : `?minutes=${failure.minutes}`}`);
  }

  const session = sessionFromTokens(result.data, state.market, deviceId, Date.now());
  if (session === null || !(await saveSession(session))) return { ...IDLE, error: "generic", reference: result.correlationId };
  await clearSignInState();
  redirect(state.next);
});

/** Sends a new code to the same number; earlier codes stop working. */
export const resendCode = sameOriginAction(async function resendCode(_previous: SignInFormState, formData: FormData): Promise<SignInFormState> {
  const locale = localeOf(formData);
  const state = await getSignInState();
  const connection = apiConnection();
  if (state === null) redirect(`/${locale}/sign-in?expired=1`);
  if (connection === null) return { ...IDLE, error: "notConfigured" };

  const result = await requestSignInChallenge(connection, state.market, { phoneNumber: state.phoneNumber, accountType: "CUSTOMER", language: locale });
  if (!result.ok) {
    const failure = challengeFailure(result.problem, "");
    return failure;
  }
  await saveSignInState(stateFrom(result.data, state.phoneNumber, state.market, state.next));
  redirect(`/${locale}/sign-in/code?resent=1`);
});
