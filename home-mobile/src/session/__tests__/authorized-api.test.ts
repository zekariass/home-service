// Requests as the signed-in customer (authorized-api.ts): Bearer from memory, one retry with a
// fresh token after a 401, and the step-up problem passed through untouched.
import { createApiClient } from '@/api/client';
import { AccessTokens } from '@/session/access-tokens';
import { createAuthorizedApi, isStepUpRequired } from '@/session/authorized-api';
import { DeviceIdentity } from '@/session/device-id';
import { MemorySecureStore } from '@/session/secure-store';
import { SessionStore } from '@/session/session-store';
import { jsonResponse } from '@/test/test-services';

const NOW = new Date('2026-12-24T05:00:00Z');
const SESSION = { kind: 'customer', refreshToken: 'refresh-1', refreshTokenExpiresAt: '2027-01-23T05:00:00Z', sessionId: 's1', accountId: 'a1' } as const;
const tokensFor = (n: number) => ({
  tokenType: 'Bearer',
  accessToken: `access-${n}`,
  expiresIn: 600,
  refreshToken: `refresh-${n + 1}`,
  refreshTokenExpiresAt: '2027-01-23T05:00:00Z',
  sessionId: 's1',
  accountId: 'a1',
  accountType: 'CUSTOMER',
});

function setup(answer: (path: string, authorization: string | undefined, call: number) => Response) {
  let calls = 0;
  const fetch = jest.fn(async (url: string, init: RequestInit) => answer(new URL(url).pathname, (init.headers as Record<string, string>).Authorization, ++calls));
  const api = createApiClient({ config: { baseUrl: 'https://api.example.test', market: 'ET' }, fetch: fetch as unknown as typeof globalThis.fetch, sleep: async () => undefined });
  const secureStore = new MemorySecureStore();
  const tokens = new AccessTokens({ api, sessions: new SessionStore(secureStore, false, () => NOW), device: new DeviceIdentity({ secureStore, newId: () => 'test-device-1' }), now: () => NOW });
  tokens.begin(SESSION, { accessToken: 'access-0', expiresIn: 600 });
  return { fetch, authorized: createAuthorizedApi(api, tokens), tokens };
}

describe('AuthorizedApi', () => {
  it('sends the access token held in memory as Bearer', async () => {
    const { authorized, fetch } = setup(() => jsonResponse(200, { ok: true }));

    await authorized.request('GET', '/api/v1/customer/profile');

    expect((fetch.mock.calls[0][1] as RequestInit).headers).toMatchObject({ Authorization: 'Bearer access-0' });
  });

  it('after a 401, refreshes once and sends the request again with the new token', async () => {
    const { authorized, fetch } = setup((path, authorization) => {
      if (path === '/api/v1/auth/tokens/refresh') return jsonResponse(200, tokensFor(1));
      return authorization === 'Bearer access-1' ? jsonResponse(200, { ok: true }) : jsonResponse(401, { title: 'Unauthorized', status: 401 });
    });

    await expect(authorized.request('GET', '/api/v1/customer/profile')).resolves.toEqual({ ok: true });

    expect(fetch.mock.calls.map(([url]) => new URL(url as string).pathname)).toEqual([
      '/api/v1/customer/profile',
      '/api/v1/auth/tokens/refresh',
      '/api/v1/customer/profile',
    ]);
  });

  it('passes the step-up problem through without refreshing or sending again', async () => {
    const { authorized, fetch } = setup(() => jsonResponse(401, { type: 'urn:home-service:problem:step-up-required', title: 'Verification required', status: 401 }));

    const error = await authorized.request('PATCH', '/api/v1/customer/profile', { body: { lockVersion: 1, email: null } }).catch((caught: unknown) => caught);

    expect(isStepUpRequired(error)).toBe(true);
    expect(fetch).toHaveBeenCalledTimes(1);
  });

  it('with retryUnauthorized false (a step-up code), a 401 is the answer: no refresh, sent once', async () => {
    const { authorized, fetch } = setup(() => jsonResponse(401, { title: 'Unauthorized', status: 401 }));

    await expect(authorized.request('POST', '/api/v1/auth/step-up/verifications', { body: {}, retryUnauthorized: false })).rejects.toMatchObject({ status: 401 });

    expect(fetch).toHaveBeenCalledTimes(1);
  });
});
