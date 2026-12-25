import type { ApiProblem } from "@/lib/api/http";
import { PROBLEM_TYPES } from "@/lib/api/http";
import type { CustomerProfile, CustomerProfileChanges } from "@/lib/api/customer";

/*
 * The settings forms (customer.yaml profile and data requests, identity.yaml step-up). Pure
 * functions, tested without a server. Values are personal data: never logged.
 */

export type SettingsError =
  | "invalid"
  | "nothingChanged"
  | "conflict"
  | "alreadyOpen"
  | "tooManyChanges"
  | "tooManyRequests"
  | "stepUpLocked"
  | "sessionEnded"
  | "unavailable"
  | "generic";

export type SettingsFieldError = "firstNameRequired" | "emailInvalid" | "tooLong" | "invalid";

/** A step-up in progress: the code was sent; the form asks for it and sends the change again. */
export interface StepUpPrompt {
  readonly challengeId: string;
  readonly codeLength: number;
}

export interface SettingsFormState {
  readonly error: SettingsError | null;
  readonly fieldErrors: Readonly<Record<string, SettingsFieldError>>;
  readonly inputs: Readonly<Record<string, string>>;
  readonly stepUp: StepUpPrompt | null;
  /** The step-up code was wrong or malformed. */
  readonly stepUpError: "codeWrong" | "codeFormat" | null;
  readonly minutes: number | null;
  readonly reference: string | null;
}

export const IDLE_SETTINGS: SettingsFormState = { error: null, fieldErrors: {}, inputs: {}, stepUp: null, stepUpError: null, minutes: null, reference: null };

export const NAME_MAX_LENGTH = 100;
export const EMAIL_MAX_LENGTH = 254;
const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

export interface ProfileInputs {
  readonly firstName: string;
  readonly lastName: string;
  readonly email: string;
}

/**
 * The changes to send: only fields that differ from the profile as read. An emptied last name or
 * email is cleared (`null`); the first name can be changed but not cleared. Changing the email is
 * what needs a step-up, so it is sent only when it really changes.
 */
export function profileChanges(
  profile: Pick<CustomerProfile, "firstName" | "lastName" | "email" | "lockVersion">,
  inputs: ProfileInputs,
): { changes: CustomerProfileChanges | null; fieldErrors: Record<string, SettingsFieldError> } {
  const fieldErrors: Record<string, SettingsFieldError> = {};
  const firstName = inputs.firstName.trim();
  const lastName = inputs.lastName.trim();
  const email = inputs.email.trim();
  if (firstName === "") fieldErrors.firstName = "firstNameRequired";
  else if (firstName.length > NAME_MAX_LENGTH) fieldErrors.firstName = "tooLong";
  if (lastName.length > NAME_MAX_LENGTH) fieldErrors.lastName = "tooLong";
  if (email !== "" && (email.length > EMAIL_MAX_LENGTH || !EMAIL.test(email))) fieldErrors.email = "emailInvalid";
  if (Object.keys(fieldErrors).length > 0) return { changes: null, fieldErrors };

  const changes: { -readonly [K in keyof CustomerProfileChanges]: CustomerProfileChanges[K] } = { lockVersion: profile.lockVersion };
  if (firstName !== (profile.firstName ?? "")) changes.firstName = firstName;
  if (lastName !== (profile.lastName ?? "")) changes.lastName = lastName === "" ? null : lastName;
  if (email !== (profile.email ?? "")) changes.email = email === "" ? null : email;
  return { changes: Object.keys(changes).length > 1 ? changes : null, fieldErrors };
}

export function minutesOf(seconds: number | null): number | null {
  return seconds === null ? null : Math.max(1, Math.ceil(seconds / 60));
}

/** True for identity's answer "this change needs a fresh step-up". */
export function needsStepUp(problem: ApiProblem): boolean {
  return problem.status === 401 && problem.type === PROBLEM_TYPES.stepUpRequired;
}

/** What a failed profile or data-request write shows. */
export function settingsWriteFailure(problem: ApiProblem, inputs: Record<string, string>): SettingsFormState {
  const base: SettingsFormState = { ...IDLE_SETTINGS, inputs, reference: problem.correlationId };
  switch (problem.status) {
    case 401:
      return { ...base, error: "sessionEnded" };
    case 409:
      return { ...base, error: problem.type === PROBLEM_TYPES.customerStateConflict ? "alreadyOpen" : "conflict" };
    case 422:
      return { ...base, error: "invalid" };
    case 429:
      return { ...base, error: "tooManyChanges", minutes: minutesOf(problem.retryAfterSeconds) };
    case 503:
    case null:
      return { ...base, error: "unavailable" };
    default:
      return { ...base, error: "generic" };
  }
}

/** What a failed step-up verification shows: the prompt stays, unless sign-in is paused. */
export function stepUpFailure(problem: ApiProblem, prompt: StepUpPrompt, inputs: Record<string, string>): SettingsFormState {
  const base: SettingsFormState = { ...IDLE_SETTINGS, inputs, stepUp: prompt };
  switch (problem.status) {
    case 400:
      return { ...base, stepUpError: "codeFormat" };
    case 401:
      return { ...base, stepUpError: "codeWrong" };
    case 429:
      return { ...IDLE_SETTINGS, inputs, error: "stepUpLocked", minutes: minutesOf(problem.retryAfterSeconds) };
    case 503:
    case null:
      return { ...base, error: "unavailable" };
    default:
      return { ...base, error: "generic", reference: problem.correlationId };
  }
}
