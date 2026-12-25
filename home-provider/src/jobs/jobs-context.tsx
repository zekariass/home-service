// The job screens' state for one signed-in session: the pending answers (offer-answers.ts) and
// the saved jobs (saved-jobs.ts), made again for every session so nothing of one session's
// answers reaches the next. And the loading hooks of the Jobs tab, the offer and the job screens.
import { createContext, useCallback, useContext, useEffect, useState, type ReactNode } from 'react';

import { isHttpError } from '@/api/client';
import { ApiNotConfiguredError } from '@/cache/cached-resource';
import { useNetworkStatus } from '@/network/network-status';
import { useServices } from '@/services/app-services';
import { NotSignedInError } from '@/session/access-tokens';
import { useSession } from '@/session/session-context';

import { getMyJob, getMyJobOffer, listMyJobOffers, listMyJobs, type MyJob, type MyJobOffer } from './jobs-api';
import { OfferAnswers } from './offer-answers';
import { SavedJobsStore, toSavedJob, type SavedJob, type SavedJobs } from './saved-jobs';

interface JobsContextValue {
  readonly answers: OfferAnswers | null;
  readonly saved: SavedJobsStore;
}

const JobsContext = createContext<JobsContextValue | null>(null);

export function JobsProvider({ children }: { readonly children: ReactNode }) {
  const { authorizedApi, newId, cache, now } = useServices();
  const { session } = useSession();
  // A new value for every session: pending keys and queued saves never cross sessions. Kept in
  // state rather than useMemo, which React may recompute at will (that would drop a kept key).
  const make = () => ({
    session,
    value: { answers: authorizedApi === null ? null : new OfferAnswers(authorizedApi, newId), saved: new SavedJobsStore(cache, now) },
  });
  const [made, setMade] = useState(make);
  let current = made;
  if (made.session !== session) {
    current = make();
    setMade(current); // the session changed: adjust while rendering, before anything is shown
  }
  const value = current.value;
  return <JobsContext.Provider value={value}>{children}</JobsContext.Provider>;
}

export function useJobs(): JobsContextValue {
  const value = useContext(JobsContext);
  if (value === null) {
    throw new Error('useJobs needs a JobsProvider');
  }
  return value;
}

/**
 * No provider account behind the session: the development placeholder (no token). Its lists
 * are empty rather than an error.
 */
const noAccount = (error: unknown) => error instanceof NotSignedInError;

/** Loads again when the cache is cleared (sign-out) and when `reload` is called. */
function useReload(): readonly [number, () => void] {
  const { cache } = useServices();
  const [attempt, setAttempt] = useState(0);
  const reload = useCallback(() => setAttempt((value) => value + 1), []);
  useEffect(() => {
    const signal = cache.clearSignal;
    signal.addEventListener('abort', reload, { once: true });
    return () => signal.removeEventListener('abort', reload);
  }, [cache, attempt, reload]);
  return [attempt, reload];
}

export type OffersState =
  | { readonly status: 'loading' }
  | { readonly status: 'offline' }
  | { readonly status: 'ready'; readonly offers: readonly MyJobOffer[] }
  | { readonly status: 'error'; readonly error: unknown };

/** The open offers. Online only: offers are never kept on the device. */
export function useOffers(): { readonly state: OffersState; readonly reload: () => void } {
  const { authorizedApi } = useServices();
  const network = useNetworkStatus();
  const [attempt, reload] = useReload();
  const [state, setState] = useState<OffersState>({ status: 'loading' });
  useEffect(() => {
    if (network === 'offline' || authorizedApi === null) {
      return;
    }
    const controller = new AbortController();
    listMyJobOffers(authorizedApi, controller.signal).then(
      (list) => !controller.signal.aborted && setState({ status: 'ready', offers: list.items }),
      (error: unknown) =>
        !controller.signal.aborted && setState(noAccount(error) ? { status: 'ready', offers: [] } : { status: 'error', error }),
    );
    return () => controller.abort();
  }, [authorizedApi, network, attempt]);
  if (network === 'offline') {
    return { state: { status: 'offline' }, reload };
  }
  if (authorizedApi === null) {
    return { state: { status: 'error', error: new ApiNotConfiguredError() }, reload };
  }
  return { state, reload };
}

export type UpcomingState =
  | { readonly status: 'loading' }
  | {
      readonly status: 'ready';
      /** Null when nothing is saved and nothing could be loaded (offline on first use). */
      readonly saved: SavedJobs | null;
      /** True while the list shown is the saved one, not a fresh answer. */
      readonly fromCache: boolean;
      readonly refreshError?: unknown;
    }
  | { readonly status: 'error'; readonly error: unknown };

/** The upcoming jobs: the saved list at once, then the server's when online, which replaces it. */
export function useUpcomingJobs(): { readonly state: UpcomingState; readonly reload: () => void } {
  const { authorizedApi, cache } = useServices();
  const { saved: store } = useJobs();
  const network = useNetworkStatus();
  const [attempt, reload] = useReload();
  const [state, setState] = useState<UpcomingState>({ status: 'loading' });
  useEffect(() => {
    const controller = new AbortController();
    const show = (next: UpcomingState) => !controller.signal.aborted && setState(next);
    void (async () => {
      const epoch = cache.epoch;
      const saved = await store.read();
      if (saved !== null) {
        show({ status: 'ready', saved, fromCache: true });
      }
      if (network === 'offline' || authorizedApi === null) {
        if (saved === null) {
          show({ status: 'ready', saved: null, fromCache: true });
        }
        return;
      }
      try {
        const list = await listMyJobs(authorizedApi, controller.signal);
        const next = await store.replace(list.items, epoch);
        if (next !== null) {
          show({ status: 'ready', saved: next, fromCache: false });
        }
      } catch (error) {
        if (noAccount(error)) {
          show({ status: 'ready', saved: null, fromCache: false });
        } else if (saved === null) {
          show({ status: 'error', error });
        } else {
          show({ status: 'ready', saved, fromCache: true, refreshError: error });
        }
      }
    })();
    return () => controller.abort();
  }, [authorizedApi, cache, store, network, attempt]);
  return { state, reload };
}

export type JobState =
  | { readonly status: 'loading' }
  | { readonly status: 'ready'; readonly job: SavedJob; readonly fromCache: boolean; readonly storedAt?: string; readonly refreshError?: unknown }
  /** Not (or no longer) this provider's job: what was kept of it is deleted. */
  | { readonly status: 'gone' }
  | { readonly status: 'error'; readonly error: unknown };

/** One job: the saved copy at once (readable offline), then getMyJob when online. */
export function useJob(assignmentId: string): { readonly state: JobState; readonly reload: () => void } {
  const { authorizedApi, cache } = useServices();
  const { saved: store } = useJobs();
  const network = useNetworkStatus();
  const [attempt, reload] = useReload();
  const [state, setState] = useState<JobState>({ status: 'loading' });
  useEffect(() => {
    const controller = new AbortController();
    const show = (next: JobState) => !controller.signal.aborted && setState(next);
    void (async () => {
      const epoch = cache.epoch;
      const saved = await store.read();
      const kept = saved?.jobs.find((job) => job.assignmentId === assignmentId);
      if (kept !== undefined) {
        show({ status: 'ready', job: kept, fromCache: true, storedAt: saved?.fetchedAt });
      }
      if (network === 'offline' || authorizedApi === null) {
        if (kept === undefined) {
          show({ status: 'error', error: new OfflineWithoutCopyError() });
        }
        return;
      }
      let fresh: MyJob;
      try {
        fresh = await getMyJob(authorizedApi, assignmentId, controller.signal);
      } catch (error) {
        if (isHttpError(error, 404)) {
          await store.remove(assignmentId);
          show({ status: 'gone' });
        } else if (kept === undefined) {
          show({ status: 'error', error });
        } else {
          show({ status: 'ready', job: kept, fromCache: true, storedAt: saved?.fetchedAt, refreshError: error });
        }
        return;
      }
      if (controller.signal.aborted) {
        return;
      }
      const next = await store.upsert(fresh, epoch);
      if (next !== null) {
        show({ status: 'ready', job: next.jobs.find((job) => job.assignmentId === assignmentId) ?? toSavedJob(fresh), fromCache: false });
      }
    })();
    return () => controller.abort();
  }, [authorizedApi, cache, store, network, assignmentId, attempt]);
  return { state, reload };
}

/** Offline, and this job was never saved on this phone. */
export class OfflineWithoutCopyError extends Error {
  constructor() {
    super('Offline, and nothing is saved for this job');
    this.name = 'OfflineWithoutCopyError';
  }
}

export type OfferState =
  | { readonly status: 'loading' }
  | { readonly status: 'ready'; readonly offer: MyJobOffer }
  | { readonly status: 'gone' }
  | { readonly status: 'offline' }
  | { readonly status: 'error'; readonly error: unknown };

/** One offer, read from the server (offers are never kept). `set` shows an answer's result. */
export function useOffer(assignmentId: string): {
  readonly state: OfferState;
  readonly reload: () => void;
  readonly set: (state: OfferState) => void;
} {
  const { authorizedApi } = useServices();
  const network = useNetworkStatus();
  const [attempt, reload] = useReload();
  const [state, setState] = useState<OfferState>({ status: 'loading' });
  useEffect(() => {
    if (authorizedApi === null || network === 'offline') {
      return;
    }
    const controller = new AbortController();
    getMyJobOffer(authorizedApi, assignmentId, controller.signal).then(
      (offer) => !controller.signal.aborted && setState({ status: 'ready', offer }),
      (error: unknown) =>
        !controller.signal.aborted && setState(isHttpError(error, 404) ? { status: 'gone' } : { status: 'error', error }),
    );
    return () => controller.abort();
  }, [authorizedApi, network, assignmentId, attempt]);
  if (authorizedApi === null) {
    return { state: { status: 'error', error: new ApiNotConfiguredError() }, reload, set: setState };
  }
  if (network === 'offline' && state.status !== 'ready') {
    return { state: { status: 'offline' }, reload, set: setState };
  }
  return { state, reload, set: setState };
}
