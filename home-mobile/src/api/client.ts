// A small fetch client for the home-service API, typed from the OpenAPI contract through
// @home-service/api-client. Tuned for slow, unstable 3G (Design §16): a timeout per attempt,
// and retries with exponential backoff for requests that are safe to repeat.
//
// Only GET is implemented, and the retry loop is GET's own. Writes (sign-in in P1.M1, a booking
// request and its payment in P1.M3) must not inherit it: make retrying an explicit per-call
// option that is allowed only together with an Idempotency-Key, and test that a write without
// one is sent once.
import type { ApiPath, Schema, paths } from '@home-service/api-client';

import type { ApiConfig } from '@/config/api-config';

/** The paths of the contract that have a GET operation. */
export type GetPath = {
  [P in ApiPath]: paths[P] extends { get: { responses: { 200: unknown } } } ? P : never;
}[ApiPath];

/** The JSON body of a GET path's 200 response. */
export type GetResponse<P extends GetPath> = paths[P] extends {
  get: { responses: { 200: { content: { 'application/json': infer Body } } } };
}
  ? Body
  : never;

export type Problem = Schema<'Problem'>;

export type ApiErrorKind = 'network' | 'timeout' | 'http' | 'invalid-response';

/** Why a request failed. `correlationId` is the reference to show for support. */
export class ApiError extends Error {
  readonly kind: ApiErrorKind;
  readonly status: number | undefined;
  readonly problem: Problem | undefined;
  readonly correlationId: string | undefined;

  constructor(
    kind: ApiErrorKind,
    message: string,
    details: { status?: number; problem?: Problem; correlationId?: string; cause?: unknown } = {},
  ) {
    super(message, { cause: details.cause });
    this.name = 'ApiError';
    this.kind = kind;
    this.status = details.status;
    this.problem = details.problem;
    this.correlationId = details.correlationId ?? details.problem?.correlationId;
  }
}

export interface ApiClientOptions {
  readonly config: ApiConfig;
  readonly fetch?: typeof fetch;
  /** Milliseconds one attempt may take before it is aborted. */
  readonly timeoutMs?: number;
  /** Attempts in all, the first included. */
  readonly maxAttempts?: number;
  /** Delay before attempt `attempt + 1`, in milliseconds. */
  readonly backoffMs?: (attempt: number) => number;
  /** Waits between attempts; rejects early when `signal` aborts. */
  readonly sleep?: (ms: number, signal?: AbortSignal) => Promise<void>;
  /** A new correlation ID per request, sent as X-Correlation-Id (1 to 64 letters, digits, hyphens). */
  readonly newCorrelationId?: () => string;
}

export interface RequestOptions {
  /** Values for `{name}` segments of the path. */
  readonly pathParams?: Readonly<Record<string, string>>;
  readonly signal?: AbortSignal;
}

export interface ApiClient {
  get<P extends GetPath>(path: P, options?: RequestOptions): Promise<GetResponse<P>>;
}

/**
 * Defaults for a slow mobile network. A 3G round trip with a cold TLS handshake can take
 * several seconds, so one attempt gets 15 s, and two retries wait about 1 s and 2 s.
 * These are engineering defaults, not product rules: tune them from field measurements.
 */
export const networkDefaults = {
  timeoutMs: 15_000,
  maxAttempts: 3,
  backoffMs: (attempt: number) => 1_000 * 2 ** (attempt - 1),
  /** A `Retry-After` longer than this is not waited for: the request fails at once instead. */
  maxRetryAfterMs: 10_000,
} as const;

/** Statuses worth retrying: the request may succeed unchanged a moment later. */
const RETRYABLE_STATUSES = new Set([408, 429, 502, 503, 504]);

const CORRELATION_ID = /^[A-Za-z0-9-]{1,64}$/;

function expandPath(path: string, pathParams: Readonly<Record<string, string>> = {}): string {
  return path.replace(/\{([^}]+)\}/g, (_, name: string) => {
    const value = pathParams[name];
    if (value === undefined) {
      throw new Error(`Missing path parameter "${name}" for ${path}`);
    }
    return encodeURIComponent(value);
  });
}

/** The error a cancelled request rejects with: the caller's own abort, never retried. */
export function abortError(): Error {
  const error = new Error('The request was cancelled');
  error.name = 'AbortError';
  return error;
}

function defaultSleep(ms: number, signal?: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    if (signal?.aborted === true) {
      reject(abortError());
      return;
    }
    const onAbort = () => {
      clearTimeout(timer);
      reject(abortError());
    };
    const timer = setTimeout(() => {
      signal?.removeEventListener('abort', onAbort);
      resolve();
    }, ms);
    signal?.addEventListener('abort', onAbort, { once: true });
  });
}

/** `Retry-After` in milliseconds, when it is a number of seconds (an HTTP date is ignored). */
function retryAfterMs(response: Response): number | undefined {
  const value = response.headers.get('Retry-After')?.trim();
  return value !== undefined && /^\d+$/.test(value) ? Number(value) * 1_000 : undefined;
}

async function readProblem(response: Response): Promise<Problem | undefined> {
  try {
    const body: unknown = await response.json();
    if (typeof body === 'object' && body !== null && typeof (body as Problem).status === 'number') {
      return body as Problem;
    }
  } catch {
    // Not JSON: a proxy or gateway page. The status is all there is.
  }
  return undefined;
}

/** What one attempt ended with. Bodies are read within the attempt's timeout. */
type AttemptOutcome =
  | { readonly kind: 'ok'; readonly body: unknown }
  | { readonly kind: 'invalid-json'; readonly status: number; readonly correlationId: string | undefined; readonly cause: unknown }
  | { readonly kind: 'retry'; readonly delayMs: number | undefined }
  | { readonly kind: 'failed'; readonly status: number; readonly problem: Problem | undefined; readonly correlationId: string | undefined };

export function createApiClient(options: ApiClientOptions): ApiClient {
  const doFetch = options.fetch ?? fetch;
  const timeoutMs = options.timeoutMs ?? networkDefaults.timeoutMs;
  const maxAttempts = Math.max(1, options.maxAttempts ?? networkDefaults.maxAttempts);
  const backoffMs = options.backoffMs ?? networkDefaults.backoffMs;
  const sleep = options.sleep ?? defaultSleep;
  const { baseUrl, market } = options.config;

  /**
   * One attempt: the request and its body under one timeout. `label` names the path template,
   * never the expanded URL, so error messages carry no IDs.
   */
  async function attempt(
    url: string,
    label: string,
    headers: Record<string, string>,
    callerSignal: AbortSignal | undefined,
    mayRetry: boolean,
    sentCorrelationId: string | undefined,
  ): Promise<AttemptOutcome> {
    const controller = new AbortController();
    let timedOut = false;
    const timer = setTimeout(() => {
      timedOut = true;
      controller.abort();
    }, timeoutMs);
    const onCallerAbort = () => controller.abort();
    callerSignal?.addEventListener('abort', onCallerAbort);
    if (callerSignal?.aborted === true) {
      controller.abort();
    }
    // Rejects when the attempt is aborted, so a body that stalls cannot outlive the timeout.
    const stopped = new Promise<never>((_resolve, reject) => {
      const onAbort = () => reject(abortError());
      if (controller.signal.aborted) {
        onAbort();
      } else {
        controller.signal.addEventListener('abort', onAbort, { once: true });
      }
    });
    stopped.catch(() => undefined);
    const bounded = <T,>(work: Promise<T>): Promise<T> => Promise.race([work, stopped]);
    try {
      const response = await bounded(doFetch(url, { method: 'GET', headers, signal: controller.signal }));
      const correlationId = response.headers.get('X-Correlation-Id') ?? sentCorrelationId;
      if (response.ok) {
        try {
          return { kind: 'ok', body: await bounded(response.json()) };
        } catch (cause) {
          if (controller.signal.aborted) {
            throw cause;
          }
          return { kind: 'invalid-json', status: response.status, correlationId, cause };
        }
      }
      if (mayRetry && RETRYABLE_STATUSES.has(response.status)) {
        const delayMs = response.status === 429 || response.status === 503 ? retryAfterMs(response) : undefined;
        if (delayMs === undefined || delayMs <= networkDefaults.maxRetryAfterMs) {
          return { kind: 'retry', delayMs };
        }
      }
      const problem = await bounded(readProblem(response));
      return { kind: 'failed', status: response.status, problem, correlationId: problem?.correlationId ?? correlationId };
    } catch (cause) {
      if (callerSignal?.aborted === true) {
        throw abortError();
      }
      throw timedOut
        ? new ApiError('timeout', `${label} timed out after ${timeoutMs} ms`, { cause })
        : new ApiError('network', `${label} failed: no response`, { cause });
    } finally {
      clearTimeout(timer);
      callerSignal?.removeEventListener('abort', onCallerAbort);
    }
  }

  return {
    async get(path, requestOptions = {}) {
      const { signal } = requestOptions;
      const label = `GET ${path}`;
      const url = `${baseUrl}${expandPath(path, requestOptions.pathParams)}`;
      const headers: Record<string, string> = { Accept: 'application/json, application/problem+json' };
      if (market !== undefined) {
        headers['X-Market'] = market;
      }
      const generated = options.newCorrelationId?.();
      const correlationId = generated !== undefined && CORRELATION_ID.test(generated) ? generated : undefined;
      if (correlationId !== undefined) {
        headers['X-Correlation-Id'] = correlationId;
      }

      for (let attemptNumber = 1; ; attemptNumber++) {
        if (signal?.aborted === true) {
          throw abortError();
        }
        const isLast = attemptNumber >= maxAttempts;
        let outcome: AttemptOutcome;
        try {
          outcome = await attempt(url, label, headers, signal, !isLast, correlationId);
        } catch (error) {
          if (isLast || !(error instanceof ApiError)) {
            throw error;
          }
          await sleep(backoffMs(attemptNumber), signal);
          continue;
        }
        switch (outcome.kind) {
          case 'ok':
            return outcome.body as never;
          case 'invalid-json':
            throw new ApiError('invalid-response', `${label} returned a body that is not JSON`, {
              status: outcome.status,
              correlationId: outcome.correlationId,
              cause: outcome.cause,
            });
          case 'retry':
            await sleep(Math.max(backoffMs(attemptNumber), outcome.delayMs ?? 0), signal);
            continue;
          case 'failed':
            throw new ApiError('http', `${label} answered ${outcome.status}`, {
              status: outcome.status,
              problem: outcome.problem,
              correlationId: outcome.correlationId,
            });
        }
      }
    },
  };
}
