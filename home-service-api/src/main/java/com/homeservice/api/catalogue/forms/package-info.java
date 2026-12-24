/**
 * The form engine (Plan P0.21, Design §5.5, §5.6): the one form definition format every client
 * renders, and the server-side validation of answers against it.
 * <p>
 * <b>Format.</b> {@code contracts/forms/form-definition.schema.json} describes it. A definition
 * has two layers. {@code questions} is the logic layer: answer keys, a fixed set of question types
 * ({@link com.homeservice.api.catalogue.forms.QuestionType}), constraints, simple show-if
 * conditions on an earlier answer, and the pricing dimension each answer sets. {@code ui} is the
 * presentation layer: sections, labels in several languages, help texts and widget hints.
 * {@link com.homeservice.api.catalogue.forms.FormDefinition} holds only the logic layer (the
 * presentation layer is checked, then left to the clients), so validation and pricing
 * dimensions cannot depend on any label: rewording, translating or reordering a form changes no
 * price.
 * <p>
 * <b>One behaviour, two validators.</b> {@link com.homeservice.api.catalogue.forms.FormValidator}
 * passes {@code contracts/test-vectors/forms.json}, and the TypeScript validator in
 * {@code packages/forms} (a follow-up of P0.07) will pass the same vectors, so that an answer the
 * client rejects is rejected here too, with the same error codes. There is deliberately no
 * expression language: conditions are {@code equals}, {@code in} and {@code includes} on one
 * earlier answer, so both validators stay small and identical.
 * <p>
 * Pure logic: no Spring beans and no database. Published to other modules as the {@code forms} named
 * interface of the catalogue module; pricing (P0.23) reads
 * {@link com.homeservice.api.catalogue.forms.PricingDimensions}.
 */
@NamedInterface("forms")
@NullMarked
package com.homeservice.api.catalogue.forms;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
