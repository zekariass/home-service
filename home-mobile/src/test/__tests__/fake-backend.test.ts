// S4 of the PR #71 review: the fake backend behaves as identity and the IdempotencyKey contract
// do (compare SessionTokensIntegrationTest and fulfilment.yaml `IdempotencyKey`), so the app's
// tests run against the real rules.
import { FAKE_CODE, FakeBackend } from '@/test/fake-backend';

const BASE = 'https://api.example.test';
const NOW = new Date('2026-12-24T05:00:00Z');

function call(backend: FakeBackend, method: string, path: string, body?: unknown, headers: Record<string, string> = {}) {
  return backend.fetch(`${BASE}${path}`, {
    method,
    headers: { 'Content-Type': 'application/json', 'X-Market': 'ET', ...headers },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
}

async function signIn(backend: FakeBackend, deviceId: string) {
  const challenge = (await (await call(backend, 'POST', '/api/v1/auth/otp/challenges', { phoneNumber: '+251900000012', accountType: 'CUSTOMER', language: 'en' })).json()) as {
    challengeId: string;
  };
  const answer = await call(backend, 'POST', '/api/v1/auth/otp/verifications', { challengeId: challenge.challengeId, code: FAKE_CODE, deviceId });
  return (await answer.json()) as { accessToken: string; refreshToken: string; sessionId: string };
}

async function refresh(backend: FakeBackend, refreshToken: string, deviceId: string) {
  return call(backend, 'POST', '/api/v1/auth/tokens/refresh', { refreshToken, deviceId });
}

describe('the fake backend', () => {
  it('signing in again on the same device replaces the earlier session; another device keeps its own', async () => {
    const backend = new FakeBackend(() => NOW);
    const first = await signIn(backend, 'device-a');
    const elsewhere = await signIn(backend, 'device-b');
    const second = await signIn(backend, 'device-a');

    expect(second.sessionId).not.toBe(first.sessionId);
    expect((await refresh(backend, first.refreshToken, 'device-a')).status).toBe(401);
    expect((await refresh(backend, second.refreshToken, 'device-a')).status).toBe(200);
    expect((await refresh(backend, elsewhere.refreshToken, 'device-b')).status).toBe(200);
  });

  it('keeps the step-up across a refresh, as identity keeps the step-up time on the session', async () => {
    const backend = new FakeBackend(() => NOW);
    const session = await signIn(backend, 'device-a');
    const auth = (token: string) => ({ Authorization: `Bearer ${token}` });
    const challenge = (await (await call(backend, 'POST', '/api/v1/auth/step-up/challenges', {}, auth(session.accessToken))).json()) as { challengeId: string };
    expect((await call(backend, 'POST', '/api/v1/auth/step-up/verifications', { challengeId: challenge.challengeId, code: FAKE_CODE }, auth(session.accessToken))).status).toBe(200);

    const refreshed = (await (await refresh(backend, session.refreshToken, 'device-a')).json()) as { accessToken: string };
    const change = await call(backend, 'PATCH', '/api/v1/customer/profile', { email: 'example@example.test', lockVersion: 0 }, auth(refreshed.accessToken));
    expect(change.status).toBe(200);
  });

  it('follows the IdempotencyKey contract: a kept answer, 4xx included, is replayed; another body is 422 key-reused', async () => {
    const backend = new FakeBackend(() => NOW);
    const session = await signIn(backend, 'device-a');
    const headers = (key: string) => ({ Authorization: `Bearer ${session.accessToken}`, 'Idempotency-Key': key });
    const invalid = { label: 'Home', values: { location: '9.01,38.76', city: 'c', sub_city: 's', woreda: 'three', landmark: 'Example gate' } };
    const valid = { label: 'Home', values: { location: '9.01,38.76', city: 'c', sub_city: 's', woreda: '03', landmark: 'Example gate' } };

    const refused = await call(backend, 'POST', '/api/v1/customer/addresses', invalid, headers('key-1'));
    expect(refused.status).toBe(422);
    const replayed = await call(backend, 'POST', '/api/v1/customer/addresses', invalid, headers('key-1'));
    expect(replayed.status).toBe(422);
    expect(await replayed.json()).toEqual(await refused.json());

    const reused = await call(backend, 'POST', '/api/v1/customer/addresses', valid, headers('key-1'));
    expect(reused.status).toBe(422);
    expect(((await reused.json()) as { type?: string }).type).toBe('urn:home-service:problem:idempotency-key-reused');

    const created = await call(backend, 'POST', '/api/v1/customer/addresses', valid, headers('key-2'));
    const again = await call(backend, 'POST', '/api/v1/customer/addresses', valid, headers('key-2'));
    expect([created.status, again.status]).toEqual([201, 201]);
    expect(backend.addresses).toHaveLength(1);
  });
});
