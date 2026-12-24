// The API types, generated from the OpenAPI contract into ./generated/openapi.ts by
// `npm run api-client:generate`. This file only adds names that are easier to use.
import type { components, operations, paths } from './generated/openapi';

export type { components, operations, paths };

/** A schema of the contract, by its name in `components.schemas`, for example `Schema<'Market'>`. */
export type Schema<Name extends keyof components['schemas']> = components['schemas'][Name];

/** The name of every schema in the contract. */
export type SchemaName = keyof components['schemas'];

/** An API path of the contract, for example `'/api/v1/markets'`. */
export type ApiPath = keyof paths;

/** The id of an operation of the contract (its `operationId`), for example `'listMarkets'`. */
export type OperationId = keyof operations;
