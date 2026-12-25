import { readApiConfig } from '@/config/api-config';

describe('readApiConfig', () => {
  it('accepts an https API with a market, and drops a trailing slash', () => {
    expect(readApiConfig({ baseUrl: 'https://api.example.test/', market: 'ET' }, false)).toEqual({
      ok: true,
      config: { baseUrl: 'https://api.example.test', market: 'ET' },
    });
  });

  it('accepts plain http only in development (the emulator reaches the host at 10.0.2.2)', () => {
    expect(readApiConfig({ baseUrl: 'http://10.0.2.2:8080', market: undefined }, true).ok).toBe(true);
    expect(readApiConfig({ baseUrl: 'http://10.0.2.2:8080', market: undefined }, false)).toEqual({
      ok: false,
      reason: 'insecure-base-url',
    });
  });

  it.each([
    [undefined, 'missing-base-url'],
    ['   ', 'missing-base-url'],
    ['api.example.test', 'invalid-base-url'],
    ['https://api.example.test?x=1', 'invalid-base-url'],
    // EXPO_PUBLIC_ values are public: no credentials in the address.
    ['https://user:pass@api.example.test', 'invalid-base-url'],
    ['https://token@api.example.test', 'invalid-base-url'],
  ])('rejects the base URL %j', (baseUrl, reason) => {
    expect(readApiConfig({ baseUrl, market: undefined }, true)).toEqual({ ok: false, reason });
  });

  it('rejects a market that is not an ISO 3166-1 alpha-2 code, and treats empty as none', () => {
    expect(readApiConfig({ baseUrl: 'https://api.example.test', market: 'et' }, true)).toEqual({
      ok: false,
      reason: 'invalid-market',
    });
    expect(readApiConfig({ baseUrl: 'https://api.example.test', market: '' }, true)).toEqual({
      ok: true,
      config: { baseUrl: 'https://api.example.test', market: undefined },
    });
  });
});
