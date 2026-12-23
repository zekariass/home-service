/**
 * <b>Training</b> module.
 * <p>
 * Training modules, assessments and certifications (Design §15.2, §7.4).
 * <p>
 * Other modules use only the types in this package (and any sub-package marked as a
 * {@link org.springframework.modulith.NamedInterface named interface}). Everything in other
 * sub-packages is internal, and the boundary test ({@code ModularityTests}) fails the build when
 * another module uses it.
 */
@ApplicationModule(displayName = "Training")
package com.homeservice.api.training;

import org.springframework.modulith.ApplicationModule;
