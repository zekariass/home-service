package com.homeservice.api.assignment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import com.homeservice.api.assignment.ProviderStandings.Standing;
import com.homeservice.api.provider.ProviderCandidateView;
import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.provider.ProviderEligibilityService;
import com.homeservice.api.provider.ProviderEligibilityView;
import com.homeservice.api.provider.ProviderInvalidInputException;
import com.homeservice.api.provider.ProviderNotFoundException;
import com.homeservice.api.provider.ProviderStatus;

/**
 * Where a provider stands for a service (assignment.yaml COMMITTED WORK WHEN THE PROVIDER OR THEIR
 * TIME CHANGES, Q7), read again on every call and fail-closed: offboarded, suspended, any other
 * status but ACTIVE, ineligible, unknown or a check refused all mean the provider may not hold the
 * work; an infrastructure failure is let through, so a listener is retried.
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
		PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
		when(transactions.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
		this.standings = new ProviderStandings(this.directory, this.eligibility, transactions);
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
		verify(this.eligibility, never()).check(any(), any());
	}

	@Test
	void aRefusedCheckOrAMissingProviderIsNotEligible() {
		provider(ProviderStatus.ACTIVE);
		when(this.eligibility.check(PROVIDER, SERVICE))
			.thenThrow(new ProviderInvalidInputException("/serviceCode", "requirements_not_configured"));
		assertThat(this.standings.of(PROVIDER, SERVICE)).isEqualTo(Standing.NOT_ELIGIBLE);

		doThrow(new ProviderNotFoundException(PROVIDER)).when(this.eligibility).check(PROVIDER, SERVICE);
		assertThat(this.standings.of(PROVIDER, SERVICE)).isEqualTo(Standing.NOT_ELIGIBLE);

		when(this.directory.find(PROVIDER)).thenReturn(Optional.empty());
		assertThat(this.standings.of(PROVIDER, SERVICE)).isEqualTo(Standing.NOT_ELIGIBLE);
	}

	@Test
	void anInfrastructureFailureIsLetThrough() {
		provider(ProviderStatus.ACTIVE);
		when(this.eligibility.check(PROVIDER, SERVICE)).thenThrow(new QueryTimeoutException("example"));

		assertThatExceptionOfType(QueryTimeoutException.class).isThrownBy(() -> this.standings.of(PROVIDER, SERVICE));
	}

	@Test
	void aStaffViewShowsAProviderWhoseStandingCannotBeReadAsNotEligible() {
		ProviderCandidateView provider = provider(ProviderStatus.ACTIVE);
		when(this.eligibility.check(PROVIDER, SERVICE)).thenThrow(new QueryTimeoutException("example"));

		assertThat(this.standings.forDisplay(provider, SERVICE)).isEqualTo(Standing.NOT_ELIGIBLE);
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
		ProviderEligibilityView view = mock(ProviderEligibilityView.class);
		when(view.eligible()).thenReturn(eligible);
		when(this.eligibility.check(PROVIDER, SERVICE)).thenReturn(view);
	}

}
