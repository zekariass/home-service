package com.homeservice.api.assignment;

import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.homeservice.api.provider.ProviderCandidateView;
import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.provider.ProviderEligibilityService;
import com.homeservice.api.provider.ProviderStatus;

/**
 * Where a provider stands now for a service they hold work of (assignment.yaml COMMITTED WORK WHEN
 * THE PROVIDER OR THEIR TIME CHANGES, Q7): read again from the provider module's published services
 * on every call, never from an event's payload, so any number of events, in any order, leads to the
 * same answer. Fail-closed: a provider the market does not have, a service without a requirement set
 * ({@code requirements_not_configured}) or one no longer offered count as not eligible.
 * <p>
 * Reads in the caller's transaction, on the caller's connection: never a transaction or connection
 * of its own, so any number of concurrent callers each need only the one connection they hold
 * (the pool budget of {@code ProviderChecks} is unchanged). The provider module's
 * {@link ProviderEligibilityService#isEligible} answers without throwing a business exception, so it
 * never marks the caller's transaction rollback-only.
 */
@Component
class ProviderStandings {

	/** The standing, most severe first. */
	enum Standing {

		/** OFFBOARDED (final). */
		OFFBOARDED,

		/** SUSPENDED. */
		SUSPENDED,

		/** Not eligible for the service now, or eligibility could not be established. */
		NOT_ELIGIBLE,

		/** ACTIVE and eligible for the service. */
		ASSIGNABLE;

		/** Why pending work of a provider standing so is cancelled. */
		AssignmentEndReason endReason() {
			return switch (this) {
				case OFFBOARDED -> AssignmentEndReason.PROVIDER_OFFBOARDED;
				case SUSPENDED -> AssignmentEndReason.PROVIDER_SUSPENDED;
				case NOT_ELIGIBLE, ASSIGNABLE -> AssignmentEndReason.PROVIDER_NOT_ELIGIBLE;
			};
		}

	}

	private static final Logger log = LoggerFactory.getLogger(ProviderStandings.class);

	private final ProviderDirectory directory;

	private final ProviderEligibilityService eligibility;

	ProviderStandings(ProviderDirectory directory, ProviderEligibilityService eligibility) {
		this.directory = directory;
		this.eligibility = eligibility;
	}

	/**
	 * The provider's standing for the service, in the current market.
	 * @throws RuntimeException for an infrastructure failure only, which the caller lets through (a
	 * listener is retried) or treats as not eligible (a read)
	 */
	Standing of(UUID providerId, String serviceCode) {
		Optional<ProviderCandidateView> provider = this.directory.find(providerId);
		if (provider.isEmpty()) {
			return Standing.NOT_ELIGIBLE;
		}
		return of(provider.get(), serviceCode);
	}

	/**
	 * {@link #of(ProviderCandidateView, String)} for a staff view: when the standing cannot be read,
	 * NOT_ELIGIBLE, so the slot shows PROVIDER_NOT_ELIGIBLE and staff look at it (fail-closed).
	 */
	Standing forDisplay(ProviderCandidateView provider, String serviceCode) {
		try {
			return of(provider, serviceCode);
		}
		catch (RuntimeException ex) {
			log.warn("Showing PROVIDER_NOT_ELIGIBLE: the standing of provider {} could not be read ({}, SQLState {})",
					provider.id(), ex.getClass().getName(), sqlState(ex));
			return Standing.NOT_ELIGIBLE;
		}
	}

	/** The SQLState of the failure's first SQLException, if any: a code, never data. */
	static @Nullable String sqlState(Throwable failure) {
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof SQLException sql) {
				return sql.getSQLState();
			}
		}
		return null;
	}

	/** {@link #of(UUID, String)} for a provider already read. */
	Standing of(ProviderCandidateView provider, String serviceCode) {
		if (provider.status() == ProviderStatus.OFFBOARDED) {
			return Standing.OFFBOARDED;
		}
		if (provider.status() == ProviderStatus.SUSPENDED) {
			return Standing.SUSPENDED;
		}
		if (provider.status() != ProviderStatus.ACTIVE) {
			return Standing.NOT_ELIGIBLE;
		}
		return this.eligibility.isEligible(provider.id(), serviceCode) ? Standing.ASSIGNABLE : Standing.NOT_ELIGIBLE;
	}

}
