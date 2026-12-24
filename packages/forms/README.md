# @home-service/forms

The shared form definition format of the service forms (Design §5.5, §5.6; Plan P0.21), for the website and the apps. Owner: P0.21 (catalogue and form engine).

The format's JSON Schema and the shared test vectors stay where P0.21 put them, in `contracts/`. This package refers to them and never copies them:

| File | What |
|---|---|
| [`contracts/forms/form-definition.schema.json`](../../contracts/forms/form-definition.schema.json) | The JSON Schema (2020-12) of a form definition, also referenced by the OpenAPI contract (`ServiceForm.definition`) |
| [`contracts/test-vectors/forms.json`](../../contracts/test-vectors/forms.json) | Forms, answers and the expected validation results that every validator must reproduce: the backend's (`com.homeservice.api.catalogue.forms`) and this package's |

Exports:

- `formDefinitionSchema`: the JSON Schema object, imported from `contracts/forms/`.
- `FORM_DEFINITION_FORMAT`: the definition format this package knows (`schemaVersion` 1).
- `FormDefinition`, `FormQuestion`, `FormUi`: the types of a definition, from the generated API types (`@home-service/api-client`). JSON Schema conditionals have no TypeScript equivalent, so `FormQuestion` allows the properties of every question type.

**Not written yet: the answer validator.** It is the TypeScript half of P0.21's shared validator and must pass every answer vector, as the backend's does. `test/vectors.ts` already loads the vectors with their types.

Tests (`npm run test -w @home-service/forms`): a full JSON Schema 2020-12 validator (ajv) accepts every vector form and every invalid definition marked `schemaRejects: false`, and rejects every one marked `schemaRejects: true`. The backend's `FormDefinitionSchemaTests` leave those flags to this test, because they need `if`/`then`, `allOf` and `oneOf`.

Check: `npm run typecheck -w @home-service/forms`.
