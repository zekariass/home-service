// The address being added or edited, shared by the pin and details screens of the account stack.
// In memory only: address values are personal data, never put in a route parameter or stored
// apart from the saved address itself.
import { createContext, useContext, useMemo, useState, type ReactNode } from 'react';

import type { AddressValues, SavedAddress } from './customer-account';

export interface AddressDraft {
  /** The saved address being edited; undefined for a new one. */
  readonly editing: SavedAddress | undefined;
  readonly label: string;
  readonly values: AddressValues;
  readonly isDefault: boolean;
  /**
   * Made once per new address and sent with every try of its save, so a retry on a poor
   * connection never saves it twice (customer.yaml, `createMyAddress`).
   */
  readonly idempotencyKey: string;
}

interface AddressDraftValue {
  readonly draft: AddressDraft | null;
  readonly setDraft: (draft: AddressDraft | null) => void;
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

export function newDraft(idempotencyKey: string): AddressDraft {
  return { editing: undefined, label: '', values: {}, isDefault: false, idempotencyKey };
}

export function draftOf(address: SavedAddress, idempotencyKey: string): AddressDraft {
  return { editing: address, label: address.label, values: address.values, isDefault: address.isDefault, idempotencyKey };
}
