// A small fetch client for the home-service API, typed from the OpenAPI contract through
// @home-service/api-client. Tuned for slow, unstable 3G (Design §16): a timeout per attempt,
// and retries with exponential backoff for requests that are safe to repeat.
//
// GET retries. A write (POST, PATCH, DELETE) is sent ONCE, unless the call carries an
// Idempotency-Key: then every attempt sends the same key, and the server answers a repeat with
// the first result (contracts/openapi/modules/fulfilment.yaml, IdempotencyKey). Token requests
// are never repeated: a refresh token is single-use, so repeating a refresh whose answer was lost
// would present a used token and revoke the session (identity.yaml, refreshTokens).
//
// Bodies and tokens are never put in error messages or logs: messages name the method and the
// path template only.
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

/** The methods of the contract's operations. */
export type HttpMethod = 'GET' | 'POST' | 'PATCH' | 'DELETE';

/** Why a request failed. `correlationId` is the reference to show for support. */
export class ApiError extends Error {
  readonly kind: ApiErrorKind;
  readonly status: number | undefined;
  readonly problem: Problem | undefined;
  readonly correlationId: string | undefined;
  /** Seconds from `Retry-After` (429 and 503), when the answer had one. */
  readonly retryAfterSeconds: number | undefined;

  constructor(
    kind: ApiErrorKind,
    message: string,
    details: { status?: number; problem?: Problem; correlationId?: string; retryAfterSeconds?: number; cause?: unknown } = {},
  ) {
    super(message, { cause: details.cause });
    this.name = 'ApiError';
    this.kind = kind;
    this.status = details.status;
    this.problem = details.problem;
    this.correlationId = details.correlationId ?? details.problem?.correlationId;
    this.retryAfterSeconds = details.retryAfterSeconds;
  }

  /** The problem `type` URN, for example `urn:home-service:problem:step-up-required`. */
  get problemType(): string | undefined {
    return this.problem?.type;
  }
}

/** True for an HTTP answer with this status. */
export function isHttpError(error: unknown, status: number): error is ApiError {
  return error instanceof ApiError && error.kind === 'http' && error.status === status;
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
  /** Query parameters. Never personal data (the contract keeps it out of URLs). */
  readonly query?: Readonly<Record<string, string | number>>;
  readonly signal?: AbortSignal;
  /** Sent as `Authorization: Bearer <token>`. Held in memory only (src/session/access-tokens.ts). */
  readonly accessToken?: string;
}

export interface WriteOptions extends RequestOptions {
  /** The JSON body. */
  readonly body?: unknown;
  /**
   * Sent as `Idempotency-Key`. Only with a key may a write be retried (the same key on every
   * attempt); without one it is sent once.
   */
  readonly idempotencyKey?: string;
  /** Milliseconds this request's attempt may take, instead of the client's default. */
  readonly timeoutMs?: number;
}

export interface ApiClient {
  get<P extends GetPath>(path: P, options?: RequestOptions): Promise<GetResponse<P>>;
  /**
   * Any operation of the contract. Resolves with the JSON body, or undefined for 204. The caller
   * names the body's type from the contract (`Schema<...>`).
   */
  request<T>(method: HttpMethod, path: ApiPath, options?: WriteOptions): Promise<T>;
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

function queryString(query: Readonly<Record<string, string | number>> | undefined): string {
  if (query === undefined) {
    return '';
  }
  const parts = Object.entries(query).map(([name, value]) => `${encodeURIComponent(name)}=${encodeURIComponent(String(value))}`);
  return parts.length === 0 ? '' : `?${parts.join('&')}`;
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
  | {
      readonly kind: 'failed';
      readonly status: number;
      readonly problem: Problem | undefined;
      readonly correlationId: string | undefined;
      readonly retryAfterSeconds: number | undefined;
    };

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
    init: { readonly method: HttpMethod; readonly body: string | undefined; readonly timeoutMs: number },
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
    }, init.timeoutMs);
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
      const response = await bounded(doFetch(url, { method: init.method, headers, body: init.body, signal: controller.signal }));
      const correlationId = response.headers.get('X-Correlation-Id') ?? sentCorrelationId;
      if (response.status === 204) {
        return { kind: 'ok', body: undefined };
      }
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
      const retryAfter = retryAfterMs(response);
      return {
        kind: 'failed',
        status: response.status,
        problem,
        correlationId: problem?.correlationId ?? correlationId,
        retryAfterSeconds: retryAfter === undefined ? undefined : retryAfter / 1_000,
      };
    } catch (cause) {
      if (callerSignal?.aborted === true) {
        throw abortError();
      }
      throw timedOut
        ? new ApiError('timeout', `${label} timed out after ${init.timeoutMs} ms`, { cause })
        : new ApiError('network', `${label} failed: no response`, { cause });
    } finally {
      clearTimeout(timer);
      callerSignal?.removeEventListener('abort', onCallerAbort);
    }
  }

  async function send(method: HttpMethod, path: string, requestOptions: WriteOptions, mayRepeat: boolean): Promise<unknown> {
    const { signal } = requestOptions;
    const label = `${method} ${path}`;
    const url = `${baseUrl}${expandPath(path, requestOptions.pathParams)}${queryString(requestOptions.query)}`;
    const headers: Record<string, string> = { Accept: 'application/json, application/problem+json' };
    if (market !== undefined) {
      headers['X-Market'] = market;
    }
    const generated = options.newCorrelationId?.();
    const correlationId = generated !== undefined && CORRELATION_ID.test(generated) ? generated : undefined;
    if (correlationId !== undefined) {
      headers['X-Correlation-Id'] = correlationId;
    }
    if (requestOptions.accessToken !== undefined) {
      headers.Authorization = `Bearer ${requestOptions.accessToken}`;
    }
    let body: string | undefined;
    if (requestOptions.body !== undefined) {
      headers['Content-Type'] = 'application/json';
      body = JSON.stringify(requestOptions.body);
    }
    if (requestOptions.idempotencyKey !== undefined) {
      headers['Idempotency-Key'] = requestOptions.idempotencyKey;
    }
    const init = { method, body, timeoutMs: requestOptions.timeoutMs ?? timeoutMs };
    const attempts = mayRepeat ? maxAttempts : 1;

    for (let attemptNumber = 1; ; attemptNumber++) {
      if (signal?.aborted === true) {
        throw abortError();
      }
      const isLast = attemptNumber >= attempts;
      let outcome: AttemptOutcome;
      try {
        outcome = await attempt(init, url, label, headers, signal, !isLast, correlationId);
      } catch (error) {
        if (isLast || !(error instanceof ApiError)) {
          throw error;
        }
        await sleep(backoffMs(attemptNumber), signal);
        continue;
      }
      switch (outcome.kind) {
        case 'ok':
          return outcome.body;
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
            retryAfterSeconds: outcome.retryAfterSeconds,
          });
      }
    }
  }

  return {
    async get(path, requestOptions = {}) {
      return (await send('GET', path, requestOptions, true)) as never;
    },
    async request<T>(method: HttpMethod, path: ApiPath, requestOptions: WriteOptions = {}): Promise<T> {
      const mayRepeat = method === 'GET' || requestOptions.idempotencyKey !== undefined;
      return (await send(method, path, requestOptions, mayRepeat)) as T;
    },
  };
}
