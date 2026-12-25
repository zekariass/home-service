// The address being added or edited, shared by the pin and details screens of the account stack.
// In memory only: address values are personal data, never put in a route parameter or stored
// apart from the saved address itself.
import { createContext, useContext, useMemo, useState, type Dispatch, type ReactNode, type SetStateAction } from 'react';

import type { KeyedAttempt } from '@/api/idempotency';

import type { AddressValues, SavedAddress } from './customer-account';

export interface AddressDraft {
  /** The saved address being edited; undefined for a new one. */
  readonly editing: SavedAddress | undefined;
  readonly label: string;
  readonly values: AddressValues;
  readonly isDefault: boolean;
  /**
   * The key and body of the last save of a NEW address whose outcome is unknown (customer.yaml,
   * `createMyAddress`; src/api/idempotency.ts). Saving the same values again reuses the key, so
   * the address is saved once; changed values, or a final answer, get a new key.
   */
  readonly lastAttempt?: KeyedAttempt;
}

interface AddressDraftValue {
  readonly draft: AddressDraft | null;
  readonly setDraft: Dispatch<SetStateAction<AddressDraft | null>>;
}

const AddressDraftContext = createContext<AddressDraftValue | null>(null);

export function AddressDraftProvider({ children }: { readonly children: ReactNode }) {
  const [draft, setDraft] = useState<AddressDraft | null>(null);
  const value = useMemo(() => ({ draft, setDraft }), [draft]);
  return <AddressDraftContext.Provider value={value}>{children}</AddressDraftContext.Provider>;
}

export function useAddressDraft(): AddressDraftValue {
  const value = useContext(AddressDraftContext);
  if (value === null) {
    throw new Error('useAddressDraft needs an AddressDraftProvider');
  }
  return value;
}

export function newDraft(): AddressDraft {
  return { editing: undefined, label: '', values: {}, isDefault: false };
}

export function draftOf(address: SavedAddress): AddressDraft {
  return { editing: address, label: address.label, values: address.values, isDefault: address.isDefault };
}
