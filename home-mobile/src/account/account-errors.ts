// What an account screen says when a save fails (customer.yaml: 409 CustomerConflict, 422
// CustomerInvalidInput, 429 CustomerTooManyRequests). Field problems come back with a JSON pointer
// each (`/values/landmark`, `/label`), and the form shows them next to their field.
import type { MessageKey } from '@home-service/i18n/mobile';

import { ApiError } from '@/api/client';
import { minutesOf } from '@/sign-in/sign-in-api';

type AccountKey = MessageKey<'mobileAccount'>;

export interface SaveProblem {
  /** Message key per field: `label`, `isDefault`, or an address field key. */
  readonly fields: Readonly<Record<string, AccountKey>>;
  /** The message for the whole form, when there is one. */
  readonly message?: { readonly key: AccountKey; readonly minutes?: number; readonly reference?: string };
}

const CODE_KEYS: Readonly<Record<string, AccountKey>> = {
  required: 'errors.required',
  too_long: 'errors.tooLong',
  max_length: 'errors.tooLong',
  unknown_city: 'errors.unknownCity',
  unknown_sub_city: 'errors.unknownSubCity',
  out_of_range: 'errors.invalidLocation',
  invalid_location: 'errors.invalidLocation',
  too_many_addresses: 'errors.tooManyAddresses',
  default_required: 'errors.defaultRequired',
};

interface InputError {
  readonly pointer: string;
  readonly code: string;
}

function inputErrorsOf(error: ApiError): readonly InputError[] {
  const errors = (error.problem as { readonly errors?: unknown } | undefined)?.errors;
  return Array.isArray(errors)
    ? errors.filter((item): item is InputError => typeof item === 'object' && item !== null && typeof item.pointer === 'string' && typeof item.code === 'string')
    : [];
}

/** The field a pointer names: `/values/sub_city` is `sub_city`, `/label` is `label`. */
function fieldOf(pointer: string): string | undefined {
  const parts = pointer.split('/').filter((part) => part.length > 0);
  if (parts[0] === 'values' && parts.length === 2) {
    return parts[1];
  }
  return parts.length === 1 ? parts[0] : undefined;
}

export function saveProblemOf(error: unknown): SaveProblem {
  if (!(error instanceof ApiError)) {
    return { fields: {}, message: { key: 'errors.saveFailed' } };
  }
  const reference = error.correlationId;
  if (error.kind === 'network') {
    return { fields: {}, message: { key: 'errors.offline' } };
  }
  if (error.kind !== 'http') {
    return { fields: {}, message: { key: 'errors.saveFailed', reference } };
  }
  switch (error.status) {
    case 404:
      return { fields: {}, message: { key: 'errors.notFound' } };
    case 409:
      return {
        fields: {},
        message: { key: error.problemType === 'urn:home-service:problem:idempotency-request-in-progress' ? 'errors.inProgress' : 'errors.conflict', reference },
      };
    case 422: {
      const fields: Record<string, AccountKey> = {};
      let message: SaveProblem['message'] = undefined;
      for (const item of inputErrorsOf(error)) {
        const key = CODE_KEYS[item.code] ?? 'errors.invalid';
        const field = fieldOf(item.pointer);
        if (item.code === 'too_many_addresses' || item.code === 'default_required' || field === undefined) {
          message = { key, reference };
        } else {
          fields[field] = key;
        }
      }
      return { fields, message: message ?? { key: Object.keys(fields).length > 0 ? 'form.errorSummary' : 'errors.invalid', reference } };
    }
    case 429: {
      const minutes = minutesOf(error.retryAfterSeconds);
      return { fields: {}, message: minutes === undefined ? { key: 'errors.tooManyChangesLater' } : { key: 'errors.tooManyChanges', minutes } };
    }
    default:
      return { fields: {}, message: { key: 'errors.saveFailed', reference } };
  }
}
