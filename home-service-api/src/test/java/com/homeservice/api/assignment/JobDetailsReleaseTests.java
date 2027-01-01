package com.homeservice.api.assignment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.homeservice.api.catalogue.CatalogueService;
import com.homeservice.api.catalogue.RiskTierView;
import com.homeservice.api.catalogue.ServiceNotFoundException;
import com.homeservice.api.catalogue.ServiceView;
import com.homeservice.api.provider.ProviderCandidateView;
import com.homeservice.api.provider.ProviderEligibilityService;
import com.homeservice.api.provider.ProviderEligibilityView;
import com.homeservice.api.provider.ProviderStatus;
import com.homeservice.api.scheduling.agreement.AgreedServiceView;

/**
 * Who may receive a job's details (assignment.yaml CUSTOMER DATA IN OFFERS AND JOBS; Q7): an
 * ACTIVE, eligible provider for a visit on an exempt risk tier, and, for an enhanced-tier visit,
 * only a provider the safeguarding gate clears for the household, whose read is then logged
 * (support.yaml ACCESS LOG, Q9); nobody else, fail-closed.
 */
class JobDetailsReleaseTests {

	static final UUID PROVIDER = UUID.fromString("01a2b000-0000-7000-8000-0000000c1b21");

	static final UUID HOUSEHOLD = UUID.fromString("01a2b000-0000-7000-8000-0000000c1b22");

	ProviderEligibilityService eligibility;

	CatalogueService catalogue;

	MarketSettings markets;

	SafeguardingGate safeguarding;

	JobDetailsRelease release;

	ProviderCandidateView provider;

	@BeforeEach
	void setUp() {
		this.eligibility = mock(ProviderEligibilityService.class);
		this.catalogue = mock(CatalogueService.class);
		this.markets = mock(MarketSettings.class);
		this.safeguarding = mock(SafeguardingGate.class);
		this.release = new JobDetailsRelease(this.eligibility, this.catalogue, this.markets, this.safeguarding);
		this.provider = provider(ProviderStatus.ACTIVE);
		currentTier("standard");
		when(this.markets.needsMeetAndGreet("standard", "standard")).thenReturn(false);
		when(this.markets.needsMeetAndGreet("enhanced-safeguarding", "standard")).thenReturn(true);
		when(this.markets.needsMeetAndGreet("standard", "enhanced-safeguarding")).thenReturn(true);
	}

	@Test
	void anActiveEligibleProviderReceivesTheDetailsOfAStandardTierVisit() {
		eligible(true);

		assertThat(this.release.decide(this.provider, service("standard"), HOUSEHOLD)).isEqualTo(JobDetailsRelease.Release.RELEASED);
	}

	@Test
	void anIneligibleProviderDoesNot() {
		eligible(false);

		assertThat(this.release.decide(this.provider, service("standard"), HOUSEHOLD)).isEqualTo(JobDetailsRelease.Release.WITHHELD);
	}

	@Test
	void aSuspendedProviderDoesNotWhateverTheTier() {
		eligible(true);

		assertThat(this.release.decide(provider(ProviderStatus.SUSPENDED), service("standard"), HOUSEHOLD)).isEqualTo(JobDetailsRelease.Release.WITHHELD);
		verify(this.eligibility, never()).check(any(), any());
	}

	@Test
	void anEnhancedTierVisitIsWithheldByItsRecordedTierOrTheCurrentOne() {
		eligible(true);

		assertThat(this.release.decide(this.provider, service("enhanced-safeguarding"), HOUSEHOLD)).isEqualTo(JobDetailsRelease.Release.WITHHELD);
		currentTier("enhanced-safeguarding");
		assertThat(this.release.decide(this.provider, service("standard"), HOUSEHOLD)).isEqualTo(JobDetailsRelease.Release.WITHHELD);
	}

	@Test
	void anEnhancedTierVisitIsReleasedAndLoggedOnlyWhenTheGateClearsTheProviderForTheHousehold() {
		eligible(true);
		when(this.safeguarding.cleared("house-cleaning", "enhanced-safeguarding", HOUSEHOLD, PROVIDER)).thenReturn(true);

		assertThat(this.release.decide(this.provider, service("enhanced-safeguarding"), HOUSEHOLD))
			.isEqualTo(JobDetailsRelease.Release.RELEASED_LOGGED);
		assertThat(this.release.decide(this.provider, service("enhanced-safeguarding"), UUID.randomUUID()))
			.isEqualTo(JobDetailsRelease.Release.WITHHELD);
	}

	@Test
	void aStandardTierVisitNeverAsksTheGate() {
		eligible(true);

		this.release.decide(this.provider, service("standard"), HOUSEHOLD);
		verify(this.safeguarding, never()).cleared(any(), any(), any(), any());
	}

	@Test
	void aCheckThatCannotBeAnsweredWithholdsThem() {
		when(this.eligibility.check(PROVIDER, "house-cleaning")).thenThrow(new IllegalStateException("down"));
		assertThat(this.release.decide(this.provider, service("standard"), HOUSEHOLD)).isEqualTo(JobDetailsRelease.Release.WITHHELD);

		when(this.catalogue.getActiveService("house-cleaning")).thenThrow(new ServiceNotFoundException("house-cleaning"));
		assertThat(this.release.decide(this.provider, service("standard"), HOUSEHOLD)).isEqualTo(JobDetailsRelease.Release.WITHHELD);
	}

	private void eligible(boolean eligible) {
		ProviderEligibilityView view = mock(ProviderEligibilityView.class);
		when(view.eligible()).thenReturn(eligible);
		when(this.eligibility.check(PROVIDER, "house-cleaning")).thenReturn(view);
	}

	private void currentTier(String code) {
		ServiceView service = mock(ServiceView.class);
		when(service.riskTier()).thenReturn(new RiskTierView(UUID.randomUUID(), code, List.of()));
		when(this.catalogue.getActiveService("house-cleaning")).thenReturn(service);
	}

	private static ProviderCandidateView provider(ProviderStatus status) {
		ProviderCandidateView provider = mock(ProviderCandidateView.class);
		when(provider.id()).thenReturn(PROVIDER);
		when(provider.status()).thenReturn(status);
		return provider;
	}

	private static AgreedServiceView service(String recordedTier) {
		return new AgreedServiceView(UUID.randomUUID(), "house-cleaning", "deep", recordedTier,
				Instant.parse("2033-05-01T06:00:00Z"));
	}

}
