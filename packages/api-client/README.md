# @home-service/api-client

The TypeScript types of the home-service REST API, generated from the OpenAPI contract in `contracts/openapi/` (Plan §1.4). Owner: P0.07 created the package; whoever changes the contract regenerates it.

```ts
import type { Schema, paths } from '@home-service/api-client';

type Market = Schema<'Market'>;
type MarketList = paths['/api/v1/markets']['get']['responses'][200]['content']['application/json'];
```

- `src/generated/openapi.ts` is **generated; never edit it by hand.** It has `paths`, `components` and `operations`, in the shape [openapi-typescript](https://openapi-ts.dev) produces. `src/index.ts` adds the `Schema`, `SchemaName`, `ApiPath` and `OperationId` helpers.
- **After changing the contract, run `npm run api-client:generate`** from the repository root and commit the result with the contract change. `npm run api-client:check`, run in the `contract` CI job, fails while the file is out of date. On a merge conflict in the generated file, regenerate it instead of merging by hand.
- How it is generated (`scripts/generate-api-client.mjs`): Redocly bundles the contract, as `npm run contract:bundle` does, so the module files and the JSON Schemas outside `contracts/openapi/` (`contracts/forms/form-definition.schema.json`) become one document; then openapi-typescript writes the types. Bundled JSON Schemas lose their `$defs`, whose definitions Redocly has already hoisted into `components.schemas` (the form definition's `Question`, `Ui` and so on). The generator runs from the contract tooling (`npm --prefix contracts ci`), because openapi-typescript supports TypeScript 5 only and the workspace uses TypeScript 6.
- JSON Schema conditionals (`if`/`then`) have no TypeScript equivalent and come out as `unknown` intersections, so the form definition's `Question` type allows every property of every question type. Validating a form definition or its answers is `@home-service/forms`'s job, not the types'.
- Types only, for now. A runtime client (for example openapi-fetch), with the base URL, the `X-Market` header and authentication, is a later task.

Check: `npm run typecheck -w @home-service/api-client`.
