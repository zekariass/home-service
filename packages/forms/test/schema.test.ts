// The format's JSON Schema, read through this package, agrees with the shared vectors when a full
// JSON Schema 2020-12 validator (ajv) applies it. The backend's FormDefinitionSchemaTests check the
// same vectors with a subset of JSON Schema and leave the `schemaRejects: true` flags to this test,
// because they need `if`/`then`, `allOf` and `oneOf`.
import { Ajv2020 } from 'ajv/dist/2020.js';
import { describe, expect, it } from 'vitest';

import { FORM_DEFINITION_FORMAT, formDefinitionSchema } from '../src/index';
import { formVectors } from './vectors';

// Ajv's default strict mode: unknown keywords and formats fail compilation.
const validate = new Ajv2020({ allErrors: true }).compile(formDefinitionSchema);

const rejectedBySchema = formVectors.invalidDefinitions.filter((vector) => vector.schemaRejects);
const acceptedBySchema = formVectors.invalidDefinitions.filter((vector) => !vector.schemaRejects);

describe('form definition schema', () => {
  it('is the format the vectors are written for', () => {
    expect(formVectors.schemaVersion).toBe(FORM_DEFINITION_FORMAT);
  });

  it('has vectors on both sides of the schema', () => {
    expect(rejectedBySchema.length).toBeGreaterThan(0);
    expect(acceptedBySchema.length).toBeGreaterThan(0);
  });

  it.each(Object.entries(formVectors.forms))('accepts the vector form %s', (_name, form) => {
    expect(validate(form), JSON.stringify(validate.errors)).toBe(true);
  });

  it.each(rejectedBySchema.map((vector) => [vector.id, vector] as const))(
    'rejects the invalid definition %s (schemaRejects: true)',
    (_id, vector) => {
      expect(validate(vector.definition)).toBe(false);
    },
  );

  it.each(acceptedBySchema.map((vector) => [vector.id, vector] as const))(
    'accepts the invalid definition %s, which only the semantic checks catch (schemaRejects: false)',
    (_id, vector) => {
      expect(validate(vector.definition), JSON.stringify(validate.errors)).toBe(true);
    },
  );

  it('lists every answer vector against a vector form', () => {
    for (const vector of formVectors.answerVectors) {
      expect(Object.keys(formVectors.forms), vector.id).toContain(vector.form);
    }
  });
});
