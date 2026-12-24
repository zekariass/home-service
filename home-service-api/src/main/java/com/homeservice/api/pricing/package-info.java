/**
 * <b>Pricing</b> module: the price book (Design §5.2, §5.6, §10.6, §15.2).
 * <p>
 * <b>Price books.</b> Each service has one price book, versioned configuration of type
 * {@code pricing.price-book} (P0.20) keyed by the service code, like its form. A price book is
 * built from the fixed rule types of {@link com.homeservice.api.pricing.PriceRuleType} (base, per
 * unit, tiered, minimum, surcharge, discount, rounding, tax), evaluated in that defined order over
 * the pricing dimensions of the service's form (P0.21), never over raw form fields. There is no
 * formula language. Every amount, percentage, rounding mode and increment comes from the price
 * book's content; the code holds no price and no default.
 * <p>
 * <b>Published API</b>, the only types other modules may use:
 * <ul>
 * <li>{@link com.homeservice.api.pricing.PricingService}: what a request costs, and immutable
 * price snapshots ({@link com.homeservice.api.pricing.PriceSnapshotView}) that record the price
 * book version and hash, the form version, the dimensions the book declares and the
 * conditions, so that {@link com.homeservice.api.pricing.PricingService#reproduce} calculates
 * the same price from them, years later.</li>
 * <li>{@link com.homeservice.api.pricing.PricingAdministration}: drafts, the Admin price preview,
 * the price test run, and publishing through maker-checker approval (Design §9.2), where the
 * checker approves the test run they reviewed, every changed or removed test case included
 * (Design §5.6).</li>
 * <li>Their records ({@link com.homeservice.api.pricing.PriceRequest},
 * {@link com.homeservice.api.pricing.PriceInput}, {@link com.homeservice.api.pricing.PriceQuote},
 * {@link com.homeservice.api.pricing.PriceLine}, ...) and exceptions.</li>
 * </ul>
 * The config type itself is internal ({@code PricingConfigTypes}): changing a price book through
 * {@code ConfigVersions} directly would skip the price test cases, so a price book version
 * published other than by {@link com.homeservice.api.pricing.PricingAdministration#approve} is
 * refused ({@code PriceBookApprovalGuard}).
 * <p>
 * <b>Price book and pay book are separate</b> (Design §10.8). Nothing here is read by provider
 * pay rules, and nothing here reads them: promotions, rounding and customer surcharges never
 * change provider pay. The pay rules module enforces this with its boundary test
 * ({@code PayRulesDependencyTests}, P0.24).
 * <p>
 * <b>Internal</b>: {@code pricing.persistence} (the snapshot entity and repository). The boundary
 * test ({@code ModularityTests}) fails the build when another module uses it. There are no REST
 * endpoints yet.
 */
@ApplicationModule(displayName = "Pricing")
@NullMarked
package com.homeservice.api.pricing;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
