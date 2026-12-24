// The shared form-engine test vectors, contracts/test-vectors/forms.json (owned by P0.21). Both the
// backend's validator and this package's validator must pass every vector; the format of each part
// is described in the file's own `schema` property.
import vectors from '../../../contracts/test-vectors/forms.json';

export interface InvalidDefinitionVector {
  readonly id: string;
  readonly definition: unknown;
  readonly at: string;
  /** Whether a JSON Schema 2020-12 validator rejects the definition with the format's schema. */
  readonly schemaRejects: boolean;
}

export interface AnswerVector {
  readonly id: string;
  /** A key of `forms`. */
  readonly form: string;
  readonly answers: unknown;
  readonly errors: readonly { readonly question: string | null; readonly code: string }[];
}

export const formVectors: {
  readonly schemaVersion: number;
  readonly forms: Readonly<Record<string, unknown>>;
  readonly answerVectors: readonly AnswerVector[];
  readonly invalidDefinitions: readonly InvalidDefinitionVector[];
  readonly errorCodes: readonly string[];
} = vectors;
