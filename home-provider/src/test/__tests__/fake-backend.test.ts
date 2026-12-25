// The fake backend behaves as identity does (compare SessionTokensIntegrationTest; S4 of the
// PR #71 review), so the app's tests run against the real rules.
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
  const challenge = (await (await call(backend, 'POST', '/api/v1/auth/otp/challenges', { phoneNumber: '+251900000012', accountType: 'PROVIDER', language: 'en' })).json()) as {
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

  it('answers for provider accounts', async () => {
    const backend = new FakeBackend(() => NOW);
    const challenge = (await (await call(backend, 'POST', '/api/v1/auth/otp/challenges', { phoneNumber: '+251900000012', accountType: 'PROVIDER', language: 'en' })).json()) as {
      challengeId: string;
    };
    const answer = await call(backend, 'POST', '/api/v1/auth/otp/verifications', { challengeId: challenge.challengeId, code: FAKE_CODE, deviceId: 'device-a' });
    expect(await answer.json()).toMatchObject({ accountType: 'PROVIDER' });
  });
});
