// Requests on behalf of the signed-in provider: the access token from memory (access-tokens.ts)
// as `Authorization: Bearer`, a refresh when it expired, and one more try after a 401 with a
// fresh token. Problems that are not about the token pass through unchanged, in particular the
// step-up problem (identity.yaml, `urn:home-service:problem:step-up-required`): no provider
// action asks for one yet, and a screen that meets it reports it like any other refusal.
// Copied from the customer app (home-mobile, P1.M1).
import type { ApiPath } from '@home-service/api-client';

import { ApiError, isHttpError, type ApiClient, type HttpMethod, type WriteOptions } from '@/api/client';

import type { AccessTokens } from './access-tokens';

export const STEP_UP_REQUIRED = 'urn:home-service:problem:step-up-required';

/** True when the answer asks for a fresh step-up before the action. */
export function isStepUpRequired(error: unknown): error is ApiError {
  return isHttpError(error, 401) && error.problemType === STEP_UP_REQUIRED;
}

export interface AuthorizedOptions extends Omit<WriteOptions, 'accessToken'> {
  /**
   * False when a 401 is an answer about the request itself, not about the token: a wrong
   * step-up code. Sending it again with a fresh token would spend another attempt.
   */
  readonly retryUnauthorized?: boolean;
}

export interface AuthorizedApi {
  request<T>(method: HttpMethod, path: ApiPath, options?: AuthorizedOptions): Promise<T>;
}

export function createAuthorizedApi(api: ApiClient, tokens: AccessTokens): AuthorizedApi {
  return {
    async request<T>(method: HttpMethod, path: ApiPath, options: AuthorizedOptions = {}): Promise<T> {
      const { retryUnauthorized = true, ...rest } = options;
      const token = await tokens.accessToken();
      try {
        return await api.request<T>(method, path, { ...rest, accessToken: token });
      } catch (error) {
        // A 401 is answered before the request is handled, so sending it again is safe.
        if (!retryUnauthorized || !isHttpError(error, 401) || isStepUpRequired(error) || rest.signal?.aborted === true) {
          throw error;
        }
        tokens.invalidate(token);
        const fresh = await tokens.accessToken();
        return api.request<T>(method, path, { ...rest, accessToken: fresh });
      }
    },
  };
}
