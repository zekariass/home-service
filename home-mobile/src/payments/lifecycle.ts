// When the pay flow may hold and read what it shows (src/orders/live-resource.ts has the same
// rules for one record): only for the signed-in session it started in, only until sign-out's
// wipe starts, and it reads the attempt only while its screen is in view and the app is in the
// foreground.
import { useEffect, useState } from 'react';
import { AppState } from 'react-native';

import { useServices } from '@/services/app-services';
import type { Session } from '@/session/session-store';
import { useSession } from '@/session/session-context';

/**
 * True while the app is in the foreground ('active'; 'inactive' and 'background' are not), as the
 * visit screen's. Going to the background does not blur a screen, so polling checks this too.
 */
export function useAppActive(): boolean {
  const [active, setActive] = useState(AppState.currentState === 'active');
  useEffect(() => {
    const subscription = AppState.addEventListener('change', (state) => setActive(state === 'active'));
    return () => subscription.remove();
  }, []);
  return active;
}

const scopeIds = new WeakMap<Session, number>();
let nextScopeId = 0;

function scopeIdOf(session: Session): number {
  let id = scopeIds.get(session);
  if (id === undefined) {
    id = ++nextScopeId;
    scopeIds.set(session, id);
  }
  return id;
}

/**
 * A number naming the signed-in session the pay flow belongs to, or null when nothing may be shown:
 * signed out, or sign-out's wipe has started (the cache's clear signal). The checkout screen keys
 * the flow on it, so a new session starts a new flow and drops everything the earlier one held
 * in memory (the number typed, the attempt, a locked request and its Idempotency-Key); answers
 * that arrive for the earlier flow are ignored (its mounted ref).
 */
export function usePaymentScope(): number | null {
  const { cache } = useServices();
  const { session } = useSession();
  const customer = session?.kind === 'customer' ? session : null;
  const [clearedFor, setClearedFor] = useState<Session | null>(null);
  useEffect(() => {
    if (customer === null) {
      return;
    }
    const signal = cache.clearSignal;
    const onClear = () => setClearedFor(customer);
    if (signal.aborted) {
      onClear();
      return;
    }
    signal.addEventListener('abort', onClear, { once: true });
    return () => signal.removeEventListener('abort', onClear);
  }, [cache, customer]);
  if (customer === null || clearedFor === customer || cache.clearSignal.aborted) {
    return null;
  }
  return scopeIdOf(customer);
}
