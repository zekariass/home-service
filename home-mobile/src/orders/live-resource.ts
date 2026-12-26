// Loads one of the customer's records from the API and holds it in memory while the screen is
// open: no offline copy (src/orders/orders-api.ts, "Personal data"). The answer is dropped, never
// shown, when:
// - the screen goes away (its request is aborted);
// - the session changes (sign-out, a refused session, another account): the request is aborted
//   and what was shown is cleared at once;
// - the cache's clear signal fires (sign-out's wipe starting): what was shown is cleared, so the
//   ended session's data never stays on screen behind the signed-out state.
// A reload keeps showing the last answer while it runs (`refreshing`), and keeps it, with the
// failure, when the refresh fails, so a slow network never blanks a screen the customer is reading.
import { useCallback, useEffect, useMemo, useState } from 'react';

import { ApiNotConfiguredError } from '@/cache/cached-resource';
import { useServices } from '@/services/app-services';
import { NotSignedInError } from '@/session/access-tokens';
import type { AuthorizedApi } from '@/session/authorized-api';
import { useSession } from '@/session/session-context';

export type LiveState<T> =
  | { readonly status: 'loading' }
  | {
      readonly status: 'ready';
      readonly data: T;
      /** True while a reload runs; the data shown is the last answer. */
      readonly refreshing: boolean;
      /** Why the last reload failed, when the data shown is older. */
      readonly refreshError?: unknown;
    }
  | { readonly status: 'error'; readonly error: unknown };

export type Loader<T> = (api: AuthorizedApi, signal: AbortSignal) => Promise<T>;

export interface LiveResource<T> {
  readonly state: LiveState<T>;
  /** Loads again, keeping the data shown until the answer arrives. */
  readonly reload: () => void;
  /** Replaces the data shown with a newer answer, for example the visit a confirmation returned. */
  readonly replace: (data: T) => void;
}

/** What the last load of a scope ended with; `attempt` is the reload it answered. */
interface Entry<T> {
  readonly scope: object;
  readonly attempt: number;
  readonly outcome:
    | { readonly status: 'ready'; readonly data: T; readonly refreshError?: unknown }
    | { readonly status: 'error'; readonly error: unknown }
    /** The cache's clear signal fired: nothing is shown until the session changes. */
    | { readonly status: 'cleared' };
}

/**
 * `load` must be stable (useCallback) for as long as it loads the same thing; null loads nothing
 * (for example a deep link whose ID is not a UUID) and the state stays `loading`.
 *
 * What is shown belongs to one scope (the loader, the API and the session): an answer that
 * arrives for an earlier scope, or a `replace` from a screen of an earlier session, is never shown.
 */
export function useLiveResource<T>(load: Loader<T> | null): LiveResource<T> {
  const { authorizedApi, cache } = useServices();
  const { session } = useSession();
  const signedIn = session?.kind === 'customer';
  const scope = useMemo(() => ({ load, authorizedApi, session }), [load, authorizedApi, session]);
  const [attempt, setAttempt] = useState(0);
  const [entry, setEntry] = useState<Entry<T> | null>(null);
  const reload = useCallback(() => setAttempt((value) => value + 1), []);

  useEffect(() => {
    if (load === null || authorizedApi === null || !signedIn) {
      return;
    }
    const clearSignal = cache.clearSignal;
    // Not loaded while sign-out's wipe runs: the wipe ends the session, which starts a new scope.
    if (clearSignal.aborted) {
      return;
    }
    const controller = new AbortController();
    const onClear = () => {
      controller.abort();
      setEntry({ scope, attempt, outcome: { status: 'cleared' } });
    };
    clearSignal.addEventListener('abort', onClear, { once: true });
    load(authorizedApi, controller.signal).then(
      (data) => {
        if (!controller.signal.aborted) {
          setEntry({ scope, attempt, outcome: { status: 'ready', data } });
        }
      },
      (error: unknown) => {
        if (!controller.signal.aborted) {
          setEntry((previous) =>
            previous !== null && previous.scope === scope && previous.outcome.status === 'ready'
              ? { scope, attempt, outcome: { status: 'ready', data: previous.outcome.data, refreshError: error } }
              : { scope, attempt, outcome: { status: 'error', error } },
          );
        }
      },
    );
    return () => {
      clearSignal.removeEventListener('abort', onClear);
      controller.abort();
    };
  }, [scope, load, authorizedApi, cache, signedIn, attempt]);

  const replace = useCallback((data: T) => setEntry({ scope, attempt, outcome: { status: 'ready', data } }), [scope, attempt]);
  return { state: stateOf(load, authorizedApi, signedIn, scope, attempt, entry), reload, replace };
}

function stateOf<T>(load: Loader<T> | null, api: AuthorizedApi | null, signedIn: boolean, scope: object, attempt: number, entry: Entry<T> | null): LiveState<T> {
  if (load === null) {
    return { status: 'loading' };
  }
  if (api === null) {
    return { status: 'error', error: new ApiNotConfiguredError() };
  }
  if (!signedIn) {
    return { status: 'error', error: new NotSignedInError() };
  }
  // A new session, or none: nothing of the previous one stays on screen.
  if (entry === null || entry.scope !== scope || entry.outcome.status === 'cleared') {
    return { status: 'loading' };
  }
  if (entry.outcome.status === 'ready') {
    return { status: 'ready', data: entry.outcome.data, refreshing: entry.attempt !== attempt, refreshError: entry.outcome.refreshError };
  }
  // A retry after a failure shows the loading state again.
  return entry.attempt === attempt ? { status: 'error', error: entry.outcome.error } : { status: 'loading' };
}
