package com.homeservice.api.assignment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;

import com.homeservice.api.assignment.ProviderStandings.Standing;
import com.homeservice.api.provider.ProviderCandidateView;
import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.provider.ProviderEligibilityService;
import com.homeservice.api.provider.ProviderStatus;

/**
 * Where a provider stands for a service (assignment.yaml COMMITTED WORK WHEN THE PROVIDER OR THEIR
 * TIME CHANGES, Q7), read again on every call and fail-closed: offboarded, suspended, any other
 * status but ACTIVE, ineligible or unknown all mean the provider may not hold the work (the provider
 * module's isEligible answers false where its check refuses); an infrastructure failure is let
 * through, so a listener is retried.
 */
class ProviderStandingsTests {

	static final UUID PROVIDER = UUID.fromString("01a2b000-0000-7000-8000-0000000c1b31");

	static final String SERVICE = "house-cleaning";

	ProviderDirectory directory;

	ProviderEligibilityService eligibility;

	ProviderStandings standings;

	@BeforeEach
	void setUp() {
		this.directory = mock(ProviderDirectory.class);
		this.eligibility = mock(ProviderEligibilityService.class);
		this.standings = new ProviderStandings(this.directory, this.eligibility);
	}

	@Test
	void anActiveEligibleProviderIsAssignable() {
		provider(ProviderStatus.ACTIVE);
		eligible(true);

		assertThat(this.standings.of(PROVIDER, SERVICE)).isEqualTo(Standing.ASSIGNABLE);
	}

	@Test
	void anActiveIneligibleProviderIsNotEligible() {
		provider(ProviderStatus.ACTIVE);
		eligible(false);

		assertThat(this.standings.of(PROVIDER, SERVICE)).isEqualTo(Standing.NOT_ELIGIBLE);
	}

	@Test
	void theStatusDecidesBeforeTheEligibility() {
		eligible(true);

		provider(ProviderStatus.SUSPENDED);
		assertThat(this.standings.of(PROVIDER, SERVICE)).isEqualTo(Standing.SUSPENDED);
		provider(ProviderStatus.OFFBOARDED);
		assertThat(this.standings.of(PROVIDER, SERVICE)).isEqualTo(Standing.OFFBOARDED);
		provider(ProviderStatus.APPLICANT);
		assertThat(this.standings.of(PROVIDER, SERVICE)).isEqualTo(Standing.NOT_ELIGIBLE);
		verify(this.eligibility, never()).isEligible(any(), any());
	}

	@Test
	void aMissingProviderIsNotEligible() {
		eligible(true);
		when(this.directory.find(PROVIDER)).thenReturn(Optional.empty());

		assertThat(this.standings.of(PROVIDER, SERVICE)).isEqualTo(Standing.NOT_ELIGIBLE);
	}

	@Test
	void anInfrastructureFailureIsLetThrough() {
		provider(ProviderStatus.ACTIVE);
		when(this.eligibility.isEligible(PROVIDER, SERVICE)).thenThrow(new QueryTimeoutException("example"));

		assertThatExceptionOfType(QueryTimeoutException.class).isThrownBy(() -> this.standings.of(PROVIDER, SERVICE));
	}

	@Test
	void aStaffViewShowsAProviderWhoseStandingCannotBeReadAsNotEligible() {
		ProviderCandidateView provider = provider(ProviderStatus.ACTIVE);
		when(this.eligibility.isEligible(PROVIDER, SERVICE)).thenThrow(new QueryTimeoutException("example"));

		assertThat(this.standings.forDisplay(provider, SERVICE)).isEqualTo(Standing.NOT_ELIGIBLE);
	}

	@Test
	void theLoggedFailureNamesItsSqlStateAndNoData() {
		QueryTimeoutException failure = new QueryTimeoutException("example",
				new SQLException("example detail", "57014"));

		assertThat(ProviderStandings.sqlState(failure)).isEqualTo("57014");
		assertThat(ProviderStandings.sqlState(new QueryTimeoutException("example"))).isNull();
	}

	@Test
	void pendingWorkEndsWithTheReasonOfTheStanding() {
		assertThat(Standing.OFFBOARDED.endReason()).isEqualTo(AssignmentEndReason.PROVIDER_OFFBOARDED);
		assertThat(Standing.SUSPENDED.endReason()).isEqualTo(AssignmentEndReason.PROVIDER_SUSPENDED);
		assertThat(Standing.NOT_ELIGIBLE.endReason()).isEqualTo(AssignmentEndReason.PROVIDER_NOT_ELIGIBLE);
	}

	private ProviderCandidateView provider(ProviderStatus status) {
		ProviderCandidateView provider = mock(ProviderCandidateView.class);
		when(provider.id()).thenReturn(PROVIDER);
		when(provider.status()).thenReturn(status);
		when(this.directory.find(PROVIDER)).thenReturn(Optional.of(provider));
		return provider;
	}

	private void eligible(boolean eligible) {
		when(this.eligibility.isEligible(PROVIDER, SERVICE)).thenReturn(eligible);
	}

}
