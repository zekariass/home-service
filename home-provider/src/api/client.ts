// A small fetch client for the home-service API, typed from the OpenAPI contract through
// @home-service/api-client. Tuned for slow, unstable 3G (Design §16): a timeout per attempt,
// and retries with exponential backoff for requests that are safe to repeat.
//
// Only GET is implemented. Writes (accepting a job offer in P1.K1, check-in in P1.K2) need an
// Idempotency-Key before they may be retried; add them with that task, not as a blind retry.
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
  readonly sleep?: (ms: number) => Promise<void>;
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

function defaultSleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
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

export function createApiClient(options: ApiClientOptions): ApiClient {
  const doFetch = options.fetch ?? fetch;
  const timeoutMs = options.timeoutMs ?? networkDefaults.timeoutMs;
  const maxAttempts = Math.max(1, options.maxAttempts ?? networkDefaults.maxAttempts);
  const backoffMs = options.backoffMs ?? networkDefaults.backoffMs;
  const sleep = options.sleep ?? defaultSleep;
  const { baseUrl, market } = options.config;

  async function attempt(url: string, headers: Record<string, string>, signal: AbortSignal | undefined) {
    const controller = new AbortController();
    let timedOut = false;
    const timer = setTimeout(() => {
      timedOut = true;
      controller.abort();
    }, timeoutMs);
    const onCallerAbort = () => controller.abort();
    signal?.addEventListener('abort', onCallerAbort);
    try {
      return await doFetch(url, { method: 'GET', headers, signal: controller.signal });
    } catch (cause) {
      if (signal?.aborted) {
        throw cause;
      }
      throw timedOut
        ? new ApiError('timeout', `GET ${url} timed out after ${timeoutMs} ms`, { cause })
        : new ApiError('network', `GET ${url} failed: no response`, { cause });
    } finally {
      clearTimeout(timer);
      signal?.removeEventListener('abort', onCallerAbort);
    }
  }

  return {
    async get(path, requestOptions = {}) {
      const url = `${baseUrl}${expandPath(path, requestOptions.pathParams)}`;
      const headers: Record<string, string> = { Accept: 'application/json, application/problem+json' };
      if (market !== undefined) {
        headers['X-Market'] = market;
      }
      const correlationId = options.newCorrelationId?.();
      if (correlationId !== undefined && CORRELATION_ID.test(correlationId)) {
        headers['X-Correlation-Id'] = correlationId;
      }

      for (let attemptNumber = 1; ; attemptNumber++) {
        const isLast = attemptNumber >= maxAttempts;
        let response: Response;
        try {
          response = await attempt(url, headers, requestOptions.signal);
        } catch (error) {
          if (isLast || !(error instanceof ApiError)) {
            throw error;
          }
          await sleep(backoffMs(attemptNumber));
          continue;
        }

        const responseCorrelationId = response.headers.get('X-Correlation-Id') ?? correlationId;
        if (response.ok) {
          try {
            return (await response.json()) as never;
          } catch (cause) {
            throw new ApiError('invalid-response', `GET ${url} returned a body that is not JSON`, {
              status: response.status,
              correlationId: responseCorrelationId,
              cause,
            });
          }
        }
        if (!isLast && RETRYABLE_STATUSES.has(response.status)) {
          await sleep(backoffMs(attemptNumber));
          continue;
        }
        const problem = await readProblem(response);
        throw new ApiError('http', `GET ${url} answered ${response.status}`, {
          status: response.status,
          problem,
          correlationId: problem?.correlationId ?? responseCorrelationId,
        });
      }
    },
  };
}
