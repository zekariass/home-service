import { ApiError, createApiClient, networkDefaults, type ApiClientOptions } from '@/api/client';
import { jsonResponse, testMarkets } from '@/test/test-services';

function client(fetch: jest.Mock, overrides: Partial<ApiClientOptions> = {}) {
  const sleep = jest.fn(async () => undefined);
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

  it('retries a 503 with backoff, then returns the answer', async () => {
    const fetch = jest
      .fn()
      .mockResolvedValueOnce(jsonResponse(503, { title: 'Service Unavailable', status: 503 }))
      .mockResolvedValueOnce(jsonResponse(200, testMarkets));
    const { api, sleep } = client(fetch);

    await expect(api.get('/api/v1/markets')).resolves.toEqual(testMarkets);
    expect(fetch).toHaveBeenCalledTimes(2);
    expect(sleep).toHaveBeenCalledWith(networkDefaults.backoffMs(1));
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
    expect(sleep.mock.calls).toEqual([[1_000], [2_000]]);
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
});
