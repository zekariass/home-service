// Review of PR #85: what a live resource shows belongs to one session, and a sign-out's wipe
// blanks it; the rating sender is one per session and none once signed out. The session is set
// here directly, so one account can follow another without passing through the signed-out screens
// (which unmount every customer screen in the app).
import { act, renderHook, waitFor } from '@testing-library/react-native';
import type { ReactNode } from 'react';

import { ServicesProvider } from '@/services/app-services';
import type { AuthorizedApi } from '@/session/authorized-api';
import { createTestServices, type TestServices } from '@/test/test-services';

import { useLiveResource, type Loader } from '../live-resource';
import { keptRatingSender, useRatingSender } from '../rating';

let mockSession: { kind: 'customer'; sessionId: string } | null = null;
jest.mock('@/session/session-context', () => ({ useSession: () => ({ session: mockSession }) }));

const SESSION_A = { kind: 'customer' as const, sessionId: '0195c0de-0000-7000-8000-00000000a001' };
const SESSION_B = { kind: 'customer' as const, sessionId: '0195c0de-0000-7000-8000-00000000b001' };

interface Pending {
  readonly session: string | undefined;
  readonly signal: AbortSignal;
  readonly resolve: (value: string) => void;
}

/** A loader whose answers the test gives, one per call, noting the session each call was made in. */
function heldLoader() {
  const calls: Pending[] = [];
  const load: Loader<string> = (_api: AuthorizedApi, signal: AbortSignal) =>
    new Promise<string>((resolve) => {
      calls.push({ session: mockSession?.sessionId, signal, resolve });
    });
  return { calls, load };
}

let services: TestServices;

function wrapper({ children }: { children: ReactNode }) {
  return <ServicesProvider services={services}>{children}</ServicesProvider>;
}

beforeEach(() => {
  services = createTestServices();
  mockSession = SESSION_A;
});

describe('useLiveResource', () => {
  it("shows nothing of the previous account's record once another account is signed in", async () => {
    const { calls, load } = heldLoader();
    const view = await renderHook(() => useLiveResource(load), { wrapper });
    await waitFor(() => expect(calls).toHaveLength(1));
    await act(async () => calls[0].resolve('record of A'));
    expect(view.result.current.state).toMatchObject({ status: 'ready', data: 'record of A' });

    mockSession = SESSION_B;
    await view.rerender({});

    expect(view.result.current.state).toEqual({ status: 'loading' });
    await waitFor(() => expect(calls).toHaveLength(2));
    expect(calls[1].session).toBe(SESSION_B.sessionId);
    await view.unmount();
  });

  it("never shows an answer for the previous account that arrives after the new one's", async () => {
    const { calls, load } = heldLoader();
    const view = await renderHook(() => useLiveResource(load), { wrapper });
    await waitFor(() => expect(calls).toHaveLength(1));

    mockSession = SESSION_B;
    await view.rerender({});
    await waitFor(() => expect(calls).toHaveLength(2));
    expect(calls[0].signal.aborted).toBe(true);

    await act(async () => calls[1].resolve('record of B'));
    await act(async () => calls[0].resolve('record of A'));

    expect(view.result.current.state).toMatchObject({ status: 'ready', data: 'record of B' });
    await view.unmount();
  });

  it('blanks a record that is shown when the clear signal fires', async () => {
    const { calls, load } = heldLoader();
    const view = await renderHook(() => useLiveResource(load), { wrapper });
    await waitFor(() => expect(calls).toHaveLength(1));
    await act(async () => calls[0].resolve('record of A'));
    expect(view.result.current.state).toMatchObject({ status: 'ready' });

    await act(async () => {
      await services.cache.clear();
    });

    expect(view.result.current.state).toEqual({ status: 'loading' });
    await view.unmount();
  });
});

describe('useRatingSender', () => {
  it('is the same for one session, new for the next, and none is kept once signed out', async () => {
    const view = await renderHook(() => useRatingSender(), { wrapper });
    const first = view.result.current;
    expect(first).not.toBeNull();
    await view.rerender({});
    expect(view.result.current).toBe(first);

    mockSession = SESSION_B;
    await view.rerender({});
    expect(view.result.current).not.toBeNull();
    expect(view.result.current).not.toBe(first);
    expect(keptRatingSender()).toBe(view.result.current);

    mockSession = null;
    await view.rerender({});
    expect(view.result.current).toBeNull();
    expect(keptRatingSender()).toBeUndefined();
    await view.unmount();
  });

  it('is dropped by the wipe that ends a session, even with no rating screen open', async () => {
    const view = await renderHook(() => useRatingSender(), { wrapper });
    expect(keptRatingSender()).toBe(view.result.current);
    await view.unmount();
    expect(keptRatingSender()).toBeDefined();

    await services.cache.clear();

    expect(keptRatingSender()).toBeUndefined();
  });
});
