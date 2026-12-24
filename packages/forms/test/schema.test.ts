// The format's JSON Schema, read through this package, agrees with the shared vectors when a full
// JSON Schema 2020-12 validator (ajv) applies it. The backend's FormDefinitionSchemaTests check the
// same vectors with a subset of JSON Schema and leave the `schemaRejects: true` flags to this test,
// because they need `if`/`then`, `allOf` and `oneOf`.
import { Ajv2020, type ErrorObject } from 'ajv/dist/2020.js';
import { describe, expect, it } from 'vitest';

import { FORM_DEFINITION_FORMAT, formDefinitionSchema } from '../src/index';
import { formVectors } from './vectors';

// Ajv's default strict mode: unknown keywords and formats fail compilation. allowUnionTypes accepts
// the schema's `type: [...]` lists (valid JSON Schema), which strictTypes would otherwise warn about.
// verbose puts each failing subschema on its error, for the location check below.
const validate = new Ajv2020({ allErrors: true, allowUnionTypes: true, verbose: true }).compile(formDefinitionSchema);

/**
 * An ajv instancePath (`/questions/0/options`) in the vectors' `at` notation (`questions[0].options`):
 * dots between property names and map keys, [n] for array positions. Ids never start with a digit,
 * so a numeric segment is an array position.
 */
function atPath(instancePath: string): string {
  return instancePath
    .split('/')
    .slice(1)
    .map((segment) => segment.replaceAll('~1', '/').replaceAll('~0', '~'))
    .reduce((path, segment) => (/^\d+$/.test(segment) ? `${path}[${segment}]` : path ? `${path}.${segment}` : segment), '');
}

/** The property names a `not` subschema forbids: its `required` lists, also inside anyOf, oneOf and allOf. */
function forbiddenProperties(schema: unknown): string[] {
  if (schema === null || typeof schema !== 'object') {
    return [];
  }
  const node = schema as Record<string, unknown>;
  const own = Array.isArray(node['required']) ? node['required'].filter((name): name is string => typeof name === 'string') : [];
  const nested = ['anyOf', 'oneOf', 'allOf'].flatMap((keyword) =>
    Array.isArray(node[keyword]) ? (node[keyword] as unknown[]).flatMap(forbiddenProperties) : [],
  );
  return [...own, ...nested];
}

/**
 * Where an ajv error points, in `at` notation. ajv reports a missing, unexpected, badly named or
 * forbidden property on its parent object; the paths then include the property, taken from the
 * error's params or, for `not`, from the `required` list of the subschema that the object matched (`error.schema`,
 * which ajv's `verbose` option adds).
 */
function errorPaths(error: ErrorObject): string[] {
  const base = atPath(error.instancePath);
  const below = (property: string) => (base ? `${base}.${property}` : property);
  const params = error.params as Record<string, unknown>;
  const named = ['missingProperty', 'additionalProperty', 'unevaluatedProperty', 'propertyName']
    .map((key) => params[key])
    .filter((name): name is string => typeof name === 'string');
  const forbidden = error.keyword === 'not' ? forbiddenProperties(error.schema) : [];
  return [base, ...[...named, ...forbidden].map(below)];
}

/** Whether `path` is `at` or below it; every path is below the whole definition (`at` empty). */
function isAtOrBelow(path: string, at: string): boolean {
  return at === '' || path === at || path.startsWith(`${at}.`) || path.startsWith(`${at}[`);
}

const rejectedBySchema = formVectors.invalidDefinitions.filter((vector) => vector.schemaRejects);
const acceptedBySchema = formVectors.invalidDefinitions.filter((vector) => !vector.schemaRejects);

describe('form definition schema', () => {
  it('is the format the vectors are written for', () => {
    expect(formVectors.schemaVersion).toBe(FORM_DEFINITION_FORMAT);
  });

  it('converts ajv paths to the vectors\' notation', () => {
    expect(atPath('')).toBe('');
    expect(atPath('/questions/0/options/2/code')).toBe('questions[0].options[2].code');
    expect(atPath('/ui/questions/rooms/label')).toBe('ui.questions.rooms.label');
    expect(isAtOrBelow('questions[1].min', 'questions[1]')).toBe(true);
    expect(isAtOrBelow('questions[10]', 'questions[1]')).toBe(false);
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
      // Rejected for the vector's reason: some error lies at or below the offending part.
      const paths = (validate.errors ?? []).flatMap(errorPaths);
      expect(
        paths.some((path) => isAtOrBelow(path, vector.at)),
        `no error at or below "${vector.at}"; errors at: ${paths.join(', ')}`,
      ).toBe(true);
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
