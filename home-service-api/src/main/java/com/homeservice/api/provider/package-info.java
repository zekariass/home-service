/**
 * <b>Provider</b> module.
 * <p>
 * The provider recruitment pipeline, profile, documents, verification, skills, certification,
 * coverage, availability and leave (Design §15.2).
 * <p>
 * Other modules use only the types in this package (and any sub-package marked as a
 * {@link org.springframework.modulith.NamedInterface named interface}). Everything in other
 * sub-packages is internal, and the boundary test ({@code ModularityTests}) fails the build when
 * another module uses it.
 */
@ApplicationModule(displayName = "Provider")
package com.homeservice.api.provider;

import org.springframework.modulith.ApplicationModule;
