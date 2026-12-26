// A list of the customer's records, page by page (the contracts' `nextCursor`): the first page
// through useLiveResource (memory only, cleared with the session), later pages on "Show more".
// A reload starts again from the first page; the pages loaded after the old first page are
// dropped with it.
import { useCallback, useEffect, useRef, useState } from 'react';

import { useServices } from '@/services/app-services';
import type { AuthorizedApi } from '@/session/authorized-api';

import { useLiveResource, type LiveState, type Loader } from './live-resource';

export interface Page<T> {
  readonly items: readonly T[];
  readonly nextCursor?: string;
}

export type PageLoader<T> = (api: AuthorizedApi, cursor: string | undefined, signal: AbortSignal) => Promise<Page<T>>;

export interface PagedList<T> {
  readonly state: LiveState<Page<T>>;
  /** The first page's items and every page loaded after it. */
  readonly items: readonly T[];
  readonly hasMore: boolean;
  readonly loadingMore: boolean;
  readonly moreFailed: boolean;
  readonly loadMore: () => void;
  readonly reload: () => void;
}

/** The pages loaded after one first page, and how the last "Show more" went. */
interface More<T> {
  readonly base: Page<T>;
  readonly items: readonly T[];
  readonly nextCursor: string | undefined;
  readonly loading: boolean;
  readonly failed: boolean;
}

/** `loadPage` must be stable (a module constant or useCallback). */
export function usePagedList<T>(loadPage: PageLoader<T> | null): PagedList<T> {
  const { authorizedApi } = useServices();
  const first = useCallback<Loader<Page<T>>>((api, signal) => loadPage!(api, undefined, signal), [loadPage]);
  const { state, reload: reloadFirst } = useLiveResource(loadPage === null ? null : first);
  const [stored, setStored] = useState<More<T> | null>(null);
  const controller = useRef<AbortController | null>(null);

  const firstPage = state.status === 'ready' ? state.data : null;
  // Only the pages that follow the first page shown count.
  const more = stored !== null && stored.base === firstPage ? stored : null;
  // A new first page (a reload, another session) or leaving the screen stops a "Show more".
  useEffect(
    () => () => {
      controller.current?.abort();
      controller.current = null;
    },
    [firstPage],
  );

  const nextCursor = more !== null ? more.nextCursor : firstPage?.nextCursor;
  const loadMore = useCallback(() => {
    if (loadPage === null || authorizedApi === null || firstPage === null || nextCursor === undefined || controller.current !== null) {
      return;
    }
    const base = firstPage;
    const current = new AbortController();
    controller.current = current;
    const before = more;
    setStored({ base, items: before?.items ?? [], nextCursor, loading: true, failed: false });
    loadPage(authorizedApi, nextCursor, current.signal).then(
      (page) => {
        if (!current.signal.aborted) {
          controller.current = null;
          setStored({ base, items: [...(before?.items ?? []), ...page.items], nextCursor: page.nextCursor, loading: false, failed: false });
        }
      },
      () => {
        if (!current.signal.aborted) {
          controller.current = null;
          setStored({ base, items: before?.items ?? [], nextCursor, loading: false, failed: true });
        }
      },
    );
  }, [loadPage, authorizedApi, firstPage, nextCursor, more]);

  const reload = useCallback(() => {
    controller.current?.abort();
    controller.current = null;
    reloadFirst();
  }, [reloadFirst]);

  return {
    state,
    items: firstPage === null ? [] : [...firstPage.items, ...(more?.items ?? [])],
    hasMore: nextCursor !== undefined,
    loadingMore: more?.loading ?? false,
    moreFailed: more?.failed ?? false,
    loadMore,
    reload,
  };
}
