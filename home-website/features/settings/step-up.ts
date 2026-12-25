import "server-only";

import type { CustomerCaller } from "@/lib/api/customer";
import type { ApiResult } from "@/lib/api/http";
import { requestStepUpChallenge, verifyStepUpChallenge } from "@/lib/api/identity";
import type { CustomerSession } from "@/lib/session/cookies";
import { saveSession } from "@/lib/session/server";

import { IDLE_SETTINGS, minutesOf, needsStepUp, stepUpFailure, type SettingsFormState, type StepUpPrompt } from "./outcome";

/*
 * Step-up (identity.yaml `/api/v1/auth/step-up/*`): a change that needs a fresh verification is
 * answered 401 `step-up-required`; the website then sends a code to the account's phone, asks for
 * it, verifies it, keeps the new access token in the sealed session and sends the same change
 * again. The challenge ID travels in the form; it is useless without the code.
 */

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export function stepUpFrom(formData: FormData): { prompt: StepUpPrompt; code: string } | null {
  const challengeId = formData.get("stepUpChallengeId");
  const codeLength = Number(formData.get("stepUpCodeLength"));
  const code = formData.get("stepUpCode");
  if (typeof challengeId !== "string" || !UUID.test(challengeId) || !Number.isInteger(codeLength) || codeLength < 4 || codeLength > 10) return null;
  return { prompt: { challengeId, codeLength }, code: typeof code === "string" ? code.replace(/\s/g, "") : "" };
}

export type StepUpOutcome<T> =
  | { readonly kind: "done"; readonly result: ApiResult<T> }
  | { readonly kind: "form"; readonly state: SettingsFormState };

/**
 * Runs `attempt`, with a step-up when the API asks for one. With a code in the form, verifies it
 * first and runs the attempt with the new access token.
 */
export async function withStepUp<T>(
  session: CustomerSession,
  caller: CustomerCaller,
  formData: FormData,
  inputs: Record<string, string>,
  attempt: (caller: CustomerCaller) => Promise<ApiResult<T>>,
): Promise<StepUpOutcome<T>> {
  let current = caller;
  const stepUp = stepUpFrom(formData);
  if (stepUp !== null) {
    if (!new RegExp(`^[0-9]{${stepUp.prompt.codeLength}}$`).test(stepUp.code)) {
      return { kind: "form", state: { ...IDLE_SETTINGS, inputs, stepUp: stepUp.prompt, stepUpError: "codeFormat" } };
    }
    const verified = await verifyStepUpChallenge(caller.connection, session.market, session.accessToken, {
      challengeId: stepUp.prompt.challengeId,
      code: stepUp.code,
    });
    if (!verified.ok) return { kind: "form", state: stepUpFailure(verified.problem, stepUp.prompt, inputs) };
    const accessToken = verified.data.accessToken;
    await saveSession({ ...session, accessToken, accessTokenExpiresAt: Date.now() + verified.data.expiresIn * 1000 });
    current = { ...caller, accessToken };
  }

  const result = await attempt(current);
  if (result.ok || !needsStepUp(result.problem)) return { kind: "done", result };

  const challenge = await requestStepUpChallenge(caller.connection, session.market, current.accessToken);
  if (!challenge.ok) {
    if (challenge.problem.status === 429) {
      return { kind: "form", state: { ...IDLE_SETTINGS, inputs, error: "stepUpLocked", minutes: minutesOf(challenge.problem.retryAfterSeconds) } };
    }
    return { kind: "form", state: { ...IDLE_SETTINGS, inputs, error: "generic", reference: challenge.problem.correlationId } };
  }
  return {
    kind: "form",
    state: { ...IDLE_SETTINGS, inputs, stepUp: { challengeId: challenge.data.challengeId, codeLength: challenge.data.codeLength } },
  };
}
