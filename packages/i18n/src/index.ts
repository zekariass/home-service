// The shared namespaces (for example `common`, `calendar`) only. An app imports its own entry
// instead, for example `@home-service/i18n/website`, which adds its namespaces.
export * from './core';
export * from './generated/catalogs/shared';
