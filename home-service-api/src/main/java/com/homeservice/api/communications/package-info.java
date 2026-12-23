/**
 * <b>Notifications and communications</b> module.
 * <p>
 * Templates, channel adapters, reminders, in-app messaging, contact logging and follow-up
 * tasks (Design §15.2, §11).
 * <p>
 * Other modules use only the types in this package (and any sub-package marked as a
 * {@link org.springframework.modulith.NamedInterface named interface}). Everything in other
 * sub-packages is internal, and the boundary test ({@code ModularityTests}) fails the build when
 * another module uses it.
 */
@ApplicationModule(displayName = "Notifications and communications")
package com.homeservice.api.communications;

import org.springframework.modulith.ApplicationModule;
