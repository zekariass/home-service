/**
 * <b>Market configuration</b> module, and the <b>reference module</b> every other module copies
 * (AGENTS.md section 6).
 * <p>
 * Countries, cities, zones, currencies, languages, calendars, address schemas, ID types, taxes,
 * holidays, legal documents and Market Packs (Design §15.2, §13). Today it holds currencies,
 * languages and markets (platform reference data) and cities (market-scoped).
 * <p>
 * <b>Published API</b>, the only types other modules may use: the types in this package, namely
 * {@link com.homeservice.api.markets.MarketService} and its view records and exception. It also
 * implements two shared-kernel interfaces, {@code CurrencyDefinitions} and {@code MarketLookup},
 * which other modules use through the shared kernel.
 * <p>
 * <b>Internal</b>: {@code markets.persistence} (entities and repositories) and {@code markets.web}
 * (REST controller and response records). The boundary test ({@code ModularityTests}) fails the
 * build when another module uses them.
 */
@ApplicationModule(displayName = "Market configuration")
@NullMarked
package com.homeservice.api.markets;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
