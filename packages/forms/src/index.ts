// The shared form definition format (Plan P0.21, Design §5.5, §5.6). Its JSON Schema and the
// shared test vectors are owned by P0.21 and stay in contracts/: this package refers to them, it
// never copies them. The answer validator, which must pass contracts/test-vectors/forms.json like
// the backend's (com.homeservice.api.catalogue.forms), is not written yet.
import type { Schema } from '@home-service/api-client';

import formDefinitionSchema from '../../../contracts/forms/form-definition.schema.json';

/**
 * The JSON Schema (2020-12) of a form definition: contracts/forms/form-definition.schema.json.
 * It checks the structure only; the backend also checks the rules its descriptions list.
 */
export { formDefinitionSchema };

/** The definition format this package knows: a service form's `schemaVersion`. */
export const FORM_DEFINITION_FORMAT = 1;

/**
 * A form definition, as the API sends it (`ServiceForm.definition`), with the type generated from
 * the contract. JSON Schema conditionals have no TypeScript equivalent, so a question's type allows
 * the properties of every question type; the schema and the validator are what reject a mix.
 */
export type FormDefinition = Schema<'form-definition.schema'>;

/** One question of a form definition's logic layer. */
export type FormQuestion = Schema<'Question'>;

/** The presentation layer of a form definition. */
export type FormUi = Schema<'Ui'>;
