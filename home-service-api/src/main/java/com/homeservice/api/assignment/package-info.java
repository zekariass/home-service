/**
 * <b>Provider assignment</b> module (Design §8.1, §8.2, §8.6, §15.2): candidate search and
 * ranking and holds on providers' time (P1.C1a), and assignments, offers, provider responses,
 * reassignment and replacement (P1.C1b). The contract is
 * {@code contracts/openapi/modules/assignment.yaml}; its file header is the specification this
 * package follows, and the section names cited in this package (HOLDS, CONCURRENCY, CANDIDATE
 * SEARCH, ...) are its.
 * <p>
 * <b>Published API</b>, the only types other modules may use:
 * <ul>
 * <li>{@link com.homeservice.api.assignment.ProviderHolds}: booking places and releases the hold of
 * an offer version with a provisionally allocated provider, in its own transaction (HOLDS), with
 * {@link com.homeservice.api.assignment.ProviderHoldView}, the enums of its fields, and
 * {@link com.homeservice.api.assignment.ProviderHoldConflictException} (409
 * {@code provider-hold-conflict}).</li>
 * <li>{@link com.homeservice.api.assignment.CandidateTargets}: booking records what a candidate
 * search for one of its requests needs ({@link com.homeservice.api.assignment.NewCandidateTarget}),
 * so assignment never calls booking (MODULE DEPENDENCIES).</li>
 * <li>{@link com.homeservice.api.assignment.CandidateSearch}: the ranked candidate search
 * ({@link com.homeservice.api.assignment.CandidateQuery} in,
 * {@link com.homeservice.api.assignment.CandidateSearchView} out), and
 * {@link com.homeservice.api.assignment.WorkSchedules}: a provider's holds and commitments, day by
 * day ({@link com.homeservice.api.assignment.WorkScheduleView}).</li>
 * <li>The SPIs other modules implement once they exist, so that no dependency cycle forms:
 * {@link com.homeservice.api.assignment.ProviderRatingSource} (fulfilment),
 * {@link com.homeservice.api.assignment.HouseholdBlockSource} (customer and support) and
 * {@link com.homeservice.api.assignment.PreferredProviderSource} (customer). Without an
 * implementation, RATING is neutral for everyone, nobody has HOUSEHOLD_BLOCK and nobody is
 * preferred (Q16).</li>
 * <li>The events {@link com.homeservice.api.assignment.ProviderHoldEnded} and
 * {@link com.homeservice.api.assignment.ProviderSearchPointReviewRequired}: IDs and codes only.</li>
 * </ul>
 * <p>
 * <b>Dependencies.</b> Assignment calls scheduling, provider, catalogue, identity, markets and
 * administration through their published APIs, and listens to the provider module's events. It
 * never calls booking or fulfilment: they call it (MODULE DEPENDENCIES).
 * <p>
 * <b>Provider time</b> is one table of blocks (holds and commitments) guarded by a PostgreSQL
 * exclusion constraint, so two active blocks of one provider never overlap, whatever the path. Every
 * transaction that writes a provider's blocks first takes that provider's work lock, so that two
 * concurrent non-overlapping blocks cannot together exceed a work limit (CONCURRENCY). The lock
 * order is the contract's: timer rows (0), staffing records (1), assignments (2), provider locks in
 * ascending provider ID order (3), time blocks (4), scheduling's occurrences (5), and the status
 * history and audit log last (6).
 * <p>
 * <b>Privacy.</b> Distances are measured only from each provider's obfuscated search point, a
 * stored random point between the market's minimum and maximum offset from the home location, never
 * from the home itself, and rounded up before anything outside the database sees them (Q12, Q20).
 * Coordinates and map pins are never logged, returned or put in an event.
 * <p>
 * <b>Internal</b>: {@code assignment.persistence} (JDBC statements, each binding
 * {@code :marketId}) and {@code assignment.web} (the staff REST controllers).
 */
@ApplicationModule(displayName = "Provider assignment")
@NullMarked
package com.homeservice.api.assignment;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
