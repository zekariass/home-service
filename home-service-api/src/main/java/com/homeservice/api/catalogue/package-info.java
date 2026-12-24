/**
 * <b>Service catalogue</b> module.
 * <p>
 * Categories, services, variants, risk tiers, inclusions and exclusions, translations,
 * availability by coverage zone, and the customer form of each service (Design §15.2, §3, §5.1,
 * §5.5, §5.6).
 * <p>
 * <b>Published API</b>, the only types other modules may use: the types in this package, namely
 * {@link com.homeservice.api.catalogue.CatalogueService} (the catalogue as customers see it),
 * {@link com.homeservice.api.catalogue.CatalogueAdministration} (changes, for Admin),
 * {@link com.homeservice.api.catalogue.ServiceForms} (versioned forms and server-side validation
 * of answers, returning an {@link com.homeservice.api.catalogue.AnsweredForm} to store with its
 * form version), their views and exceptions; and the {@code forms} named interface
 * ({@code catalogue.forms}): the form definition format, the validator shared with
 * {@code packages/forms}, and the pricing dimensions answers give.
 * <p>
 * Forms are versioned configuration of type {@code catalogue.form} (P0.20), keyed by the service
 * code. The type constant is internal: other modules read forms through {@code ServiceForms}.
 * <p>
 * <b>Internal</b>: {@code catalogue.persistence} (entities and repositories) and
 * {@code catalogue.web} (the public read API of {@code contracts/openapi/modules/catalogue.yaml}).
 * The boundary test ({@code ModularityTests}) fails the build when another module uses them.
 */
@ApplicationModule(displayName = "Service catalogue")
@NullMarked
package com.homeservice.api.catalogue;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
