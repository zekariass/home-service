/**
 * <b>Market configuration</b> module.
 * <p>
 * Countries, cities, zones, currencies, languages, calendars, address schemas, ID types,
 * taxes, holidays, legal documents and Market Packs (Design §15.2, §13). This is the reference
 * module that every other module copies; task P0.05 builds it.
 * <p>
 * Other modules use only the types in this package (and any sub-package marked as a
 * {@link org.springframework.modulith.NamedInterface named interface}). Everything in other
 * sub-packages is internal, and the boundary test ({@code ModularityTests}) fails the build when
 * another module uses it.
 */
@ApplicationModule(displayName = "Market configuration")
package com.homeservice.api.markets;

import org.springframework.modulith.ApplicationModule;
