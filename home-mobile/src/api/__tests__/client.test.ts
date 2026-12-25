import { ApiError, createApiClient, networkDefaults, type ApiClientOptions } from '@/api/client';
import { jsonResponse, testMarkets } from '@/test/test-services';

function client(fetch: jest.Mock, overrides: Partial<ApiClientOptions> = {}) {
  const sleep = jest.fn(async (_ms: number, _signal?: AbortSignal) => undefined);
  const api = createApiClient({
    config: { baseUrl: 'https://api.example.test', market: 'ET' },
    fetch: fetch as unknown as typeof globalThis.fetch,
    sleep,
    ...overrides,
  });
  return { api, sleep };
}

describe('createApiClient', () => {
  it('GETs the path from the base URL with JSON, X-Market and a correlation ID', async () => {
    const fetch = jest.fn(async () => jsonResponse(200, testMarkets));
    const { api } = client(fetch, { newCorrelationId: () => '0b7c2d3e-4f5a-4b6c-8d7e-9f0a1b2c3d4e' });

    await expect(api.get('/api/v1/markets')).resolves.toEqual(testMarkets);

    expect(fetch).toHaveBeenCalledTimes(1);
    const [url, init] = fetch.mock.calls[0] as unknown as [string, RequestInit];
    expect(url).toBe('https://api.example.test/api/v1/markets');
    expect(init.method).toBe('GET');
    expect(init.headers).toEqual({
      Accept: 'application/json, application/problem+json',
      'X-Market': 'ET',
      'X-Correlation-Id': '0b7c2d3e-4f5a-4b6c-8d7e-9f0a1b2c3d4e',
    });
  });

  it('sends no X-Market header when no market is configured, and fills path parameters', async () => {
    const fetch = jest.fn(async () => jsonResponse(200, testMarkets.items[0]));
    const { api } = client(fetch, { config: { baseUrl: 'https://api.example.test', market: undefined } });

    await api.get('/api/v1/markets/{code}', { pathParams: { code: 'ET' } });

    const [url, init] = fetch.mock.calls[0] as unknown as [string, RequestInit];
    expect(url).toBe('https://api.example.test/api/v1/markets/ET');
    expect(init.headers).not.toHaveProperty('X-Market');
  });

  it('sends a new correlation ID with every request, and the same one on each retry of it', async () => {
    const fetch = jest
      .fn()
      .mockResolvedValueOnce(jsonResponse(503, { title: 'Service Unavailable', status: 503 }))
      .mockResolvedValue(jsonResponse(200, testMarkets));
    let next = 0;
    const { api } = client(fetch, { newCorrelationId: () => `test-correlation-${++next}` });

    await api.get('/api/v1/markets');
    await api.get('/api/v1/markets');

    const sent = fetch.mock.calls.map(([, init]) => (init as RequestInit).headers as Record<string, string>);
    expect(sent.map((headers) => headers['X-Correlation-Id'])).toEqual(['test-correlation-1', 'test-correlation-1', 'test-correlation-2']);
    expect(sent.every((headers) => headers['X-Market'] === 'ET')).toBe(true);
  });

  it('sends no correlation ID the API would reject (1 to 64 letters, digits and hyphens)', async () => {
    const fetch = jest.fn(async () => jsonResponse(200, testMarkets));
    const { api } = client(fetch, { newCorrelationId: () => 'not valid: spaces and a colon' });

    await api.get('/api/v1/markets');

    expect((fetch.mock.calls[0] as unknown as [string, RequestInit])[1].headers).not.toHaveProperty('X-Correlation-Id');
  });

  it('retries a 503 with backoff, then returns the answer', async () => {
    const fetch = jest
      .fn()
      .mockResolvedValueOnce(jsonResponse(503, { title: 'Service Unavailable', status: 503 }))
      .mockResolvedValueOnce(jsonResponse(200, testMarkets));
    const { api, sleep } = client(fetch);

    await expect(api.get('/api/v1/markets')).resolves.toEqual(testMarkets);
    expect(fetch).toHaveBeenCalledTimes(2);
    expect(sleep).toHaveBeenCalledWith(networkDefaults.backoffMs(1), undefined);
  });

  it('retries a network failure up to the attempt limit, then reports it', async () => {
    const fetch = jest.fn(async () => {
      throw new TypeError('Network request failed');
    });
    const { api, sleep } = client(fetch);

    const error = await api.get('/api/v1/markets').catch((caught: unknown) => caught);
    expect(error).toBeInstanceOf(ApiError);
    expect((error as ApiError).kind).toBe('network');
    expect(fetch).toHaveBeenCalledTimes(networkDefaults.maxAttempts);
    expect(sleep.mock.calls.map(([ms]) => ms)).toEqual([1_000, 2_000]);
  });

  it('aborts an attempt that takes longer than the timeout', async () => {
    jest.useFakeTimers();
    try {
      const fetch = jest.fn(
        (_url: string, init: RequestInit) =>
          new Promise<Response>((_resolve, reject) => {
            init.signal?.addEventListener('abort', () => reject(new Error('aborted')));
          }),
      );
      const { api } = client(fetch, { timeoutMs: 5_000, maxAttempts: 1 });

      const result = api.get('/api/v1/markets').catch((caught: unknown) => caught);
      await jest.advanceTimersByTimeAsync(5_000);

      const error = (await result) as ApiError;
      expect(error).toBeInstanceOf(ApiError);
      expect(error.kind).toBe('timeout');
    } finally {
      jest.useRealTimers();
    }
  });

  it('does not retry a 404, and keeps the problem and its correlation ID', async () => {
    const problem = { title: 'Not Found', status: 404, correlationId: 'abc-123' };
    const fetch = jest.fn(async () => jsonResponse(404, problem, { 'X-Correlation-Id': 'abc-123' }));
    const { api } = client(fetch);

    const error = (await api
      .get('/api/v1/markets/{code}', { pathParams: { code: 'ZZ' } })
      .catch((caught: unknown) => caught)) as ApiError;

    expect(fetch).toHaveBeenCalledTimes(1);
    expect(error.kind).toBe('http');
    expect(error.status).toBe(404);
    expect(error.problem).toEqual(problem);
    expect(error.correlationId).toBe('abc-123');
  });

  it('keeps the timeout running until the body is read: a stalled body times out', async () => {
    jest.useFakeTimers();
    try {
      const stalled = {
        ...jsonResponse(200, testMarkets),
        json: () => new Promise(() => undefined), // headers arrived, the body never does
      } as unknown as Response;
      const fetch = jest.fn(async () => stalled);
      const { api } = client(fetch, { timeoutMs: 5_000, maxAttempts: 1 });

      const result = api.get('/api/v1/markets').catch((caught: unknown) => caught);
      await jest.advanceTimersByTimeAsync(5_000);

      const error = (await result) as ApiError;
      expect(error).toBeInstanceOf(ApiError);
      expect(error.kind).toBe('timeout');
    } finally {
      jest.useRealTimers();
    }
  });

  it('sends nothing when the caller has already cancelled', async () => {
    const fetch = jest.fn(async () => jsonResponse(200, testMarkets));
    const { api } = client(fetch);
    const caller = new AbortController();
    caller.abort();

    await expect(api.get('/api/v1/markets', { signal: caller.signal })).rejects.toMatchObject({ name: 'AbortError' });
    expect(fetch).not.toHaveBeenCalled();
  });

  it('stops retrying when the caller cancels during the backoff wait', async () => {
    const caller = new AbortController();
    const fetch = jest.fn(async () => jsonResponse(503, { title: 'Service Unavailable', status: 503 }));
    // The default (real) wait, cut short by the caller.
    const api = createApiClient({
      config: { baseUrl: 'https://api.example.test', market: 'ET' },
      fetch: fetch as unknown as typeof globalThis.fetch,
      backoffMs: () => 60_000,
    });

    const result = api.get('/api/v1/markets', { signal: caller.signal }).catch((caught: unknown) => caught);
    await new Promise((resolve) => setTimeout(resolve, 0));
    caller.abort();

    expect(await result).toMatchObject({ name: 'AbortError' });
    expect(fetch).toHaveBeenCalledTimes(1);
  });

  it('does not attempt again after a wait that ignores the signal, once the caller cancelled', async () => {
    const caller = new AbortController();
    const fetch = jest.fn(async () => jsonResponse(503, { title: 'Service Unavailable', status: 503 }));
    const { api } = client(fetch, { sleep: async () => caller.abort() });

    await expect(api.get('/api/v1/markets', { signal: caller.signal })).rejects.toMatchObject({ name: 'AbortError' });
    expect(fetch).toHaveBeenCalledTimes(1);
  });

  it('waits as long as a short Retry-After asks, and does not retry when it asks for longer than the bound', async () => {
    const busy = (seconds: string) => jsonResponse(503, { title: 'Service Unavailable', status: 503 }, { 'Retry-After': seconds });
    const short = jest.fn().mockResolvedValueOnce(busy('5')).mockResolvedValueOnce(jsonResponse(200, testMarkets));
    const first = client(short);
    await expect(first.api.get('/api/v1/markets')).resolves.toEqual(testMarkets);
    expect(first.sleep.mock.calls.map(([ms]) => ms)).toEqual([5_000]);

    const long = jest.fn(async () => busy('120'));
    const second = client(long);
    const error = (await second.api.get('/api/v1/markets').catch((caught: unknown) => caught)) as ApiError;
    expect(error.status).toBe(503);
    expect(long).toHaveBeenCalledTimes(1);
    expect(second.sleep).not.toHaveBeenCalled();
  });

  it('names the path template in error messages, never the IDs in the URL', async () => {
    const fetch = jest.fn(async () => jsonResponse(404, { title: 'Not Found', status: 404 }));
    const { api } = client(fetch);

    const error = (await api
      .get('/api/v1/markets/{code}', { pathParams: { code: 'ZZ' } })
      .catch((caught: unknown) => caught)) as ApiError;

    expect(error.message).toBe('GET /api/v1/markets/{code} answered 404');
    expect(error.message).not.toContain('api.example.test');
  });
});

describe('createApiClient writes (P1.M1)', () => {
  it('sends a write without an Idempotency-Key once, even when it fails in a retryable way', async () => {
    const fetch = jest.fn(async () => jsonResponse(503, { title: 'Service Unavailable', status: 503 }));
    const { api } = client(fetch);

    await expect(api.request('POST', '/api/v1/auth/otp/challenges', { body: { phoneNumber: '+251900000012', accountType: 'CUSTOMER' } })).rejects.toMatchObject({
      kind: 'http',
      status: 503,
    });

    expect(fetch).toHaveBeenCalledTimes(1);
  });

  it('retries a write with an Idempotency-Key, sending the same key, body and token each time', async () => {
    const fetch = jest
      .fn()
      .mockRejectedValueOnce(new TypeError('Network request failed'))
      .mockResolvedValueOnce(jsonResponse(201, { id: 'a1' }));
    const { api } = client(fetch);

    await expect(
      api.request('POST', '/api/v1/customer/addresses', { body: { label: 'Home', values: {} }, idempotencyKey: 'key-1', accessToken: 'access-1' }),
    ).resolves.toEqual({ id: 'a1' });

    expect(fetch).toHaveBeenCalledTimes(2);
    for (const [, init] of fetch.mock.calls as [string, RequestInit][]) {
      expect(init.method).toBe('POST');
      expect(init.body).toBe(JSON.stringify({ label: 'Home', values: {} }));
      expect(init.headers).toMatchObject({ 'Idempotency-Key': 'key-1', Authorization: 'Bearer access-1', 'Content-Type': 'application/json' });
    }
  });

  it('resolves a 204 without reading a body, and puts the query in the URL', async () => {
    const fetch = jest.fn(async () => ({ ok: true, status: 204, headers: { get: () => null }, json: async () => Promise.reject(new Error('no body')) }) as unknown as Response);
    const { api } = client(fetch);

    await expect(
      api.request('DELETE', '/api/v1/customer/addresses/{addressId}', { pathParams: { addressId: 'a1' }, query: { lockVersion: 3 } }),
    ).resolves.toBeUndefined();

    expect((fetch.mock.calls[0] as unknown as [string])[0]).toBe('https://api.example.test/api/v1/customer/addresses/a1?lockVersion=3');
  });

  it('reports Retry-After seconds and the problem type of a refused write', async () => {
    const fetch = jest.fn(async () =>
      jsonResponse(429, { type: 'urn:example:too-many', title: 'Too Many Requests', status: 429 }, { 'Retry-After': '120' }),
    );
    const { api } = client(fetch);

    const error = (await api.request('POST', '/api/v1/auth/otp/challenges', { body: {} }).catch((caught: unknown) => caught)) as ApiError;

    expect(error).toBeInstanceOf(ApiError);
    expect(error.retryAfterSeconds).toBe(120);
    expect(error.problemType).toBe('urn:example:too-many');
  });
});
