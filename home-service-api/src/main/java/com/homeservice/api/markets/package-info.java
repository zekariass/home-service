/**
 * <b>Market configuration</b> module, and the <b>reference module</b> every other module copies
 * (AGENTS.md section 6).
 * <p>
 * Countries, cities, zones, currencies, languages, calendars, address schemas, ID types, taxes,
 * holidays, legal documents and Market Packs (Design §15.2, §13). Today it holds currencies,
 * languages and markets (platform reference data), and, market-scoped: cities and their
 * sub-cities, coverage zones (PostGIS polygons), the address schema, ID types, public holidays,
 * business hours and legal-document versions. Taxes and Market Packs come later.
 * <p>
 * <b>Published API</b>, the only types other modules may use: the types in this package, namely
 * the services {@link com.homeservice.api.markets.MarketService} (markets, cities, sub-cities,
 * address schema, ID types), {@link com.homeservice.api.markets.CoverageService} (point-in-zone
 * lookup), {@link com.homeservice.api.markets.BusinessCalendarService} (holidays and business time
 * for SLAs), {@link com.homeservice.api.markets.PhoneNumberService} (phone formats and
 * validation) and {@link com.homeservice.api.markets.LegalDocumentService}, their view records,
 * value types and exceptions, and the {@link com.homeservice.api.markets.Geocoder} port. It also
 * implements two shared-kernel interfaces, {@code CurrencyDefinitions} and {@code MarketLookup},
 * which other modules use through the shared kernel.
 * <p>
 * <b>Internal</b>: {@code markets.persistence} (entities and repositories), {@code markets.web}
 * (REST controllers and response records) and {@code markets.geocoding} (geocoding adapters). The
 * boundary test ({@code ModularityTests}) fails the build when another module uses them.
 */
@ApplicationModule(displayName = "Market configuration")
@NullMarked
package com.homeservice.api.markets;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
