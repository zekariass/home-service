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
 * ACTIVE, eligible provider for a visit on an exempt risk tier, and nobody else, fail-closed. The
 * enhanced-safeguarding tier is withheld until P1.S1's clearance decides it.
 */
class JobDetailsReleaseTests {

	static final UUID PROVIDER = UUID.fromString("01a2b000-0000-7000-8000-0000000c1b21");

	ProviderEligibilityService eligibility;

	CatalogueService catalogue;

	MarketSettings markets;

	JobDetailsRelease release;

	ProviderCandidateView provider;

	@BeforeEach
	void setUp() {
		this.eligibility = mock(ProviderEligibilityService.class);
		this.catalogue = mock(CatalogueService.class);
		this.markets = mock(MarketSettings.class);
		this.release = new JobDetailsRelease(this.eligibility, this.catalogue, this.markets);
		this.provider = provider(ProviderStatus.ACTIVE);
		currentTier("standard");
		when(this.markets.needsMeetAndGreet("standard", "standard")).thenReturn(false);
		when(this.markets.needsMeetAndGreet("enhanced-safeguarding", "standard")).thenReturn(true);
		when(this.markets.needsMeetAndGreet("standard", "enhanced-safeguarding")).thenReturn(true);
	}

	@Test
	void anActiveEligibleProviderReceivesTheDetailsOfAStandardTierVisit() {
		eligible(true);

		assertThat(this.release.mayReceive(this.provider, service("standard"))).isTrue();
	}

	@Test
	void anIneligibleProviderDoesNot() {
		eligible(false);

		assertThat(this.release.mayReceive(this.provider, service("standard"))).isFalse();
	}

	@Test
	void aSuspendedProviderDoesNotWhateverTheTier() {
		eligible(true);

		assertThat(this.release.mayReceive(provider(ProviderStatus.SUSPENDED), service("standard"))).isFalse();
		verify(this.eligibility, never()).check(any(), any());
	}

	@Test
	void anEnhancedTierVisitIsWithheldByItsRecordedTierOrTheCurrentOne() {
		eligible(true);

		assertThat(this.release.mayReceive(this.provider, service("enhanced-safeguarding"))).isFalse();
		currentTier("enhanced-safeguarding");
		assertThat(this.release.mayReceive(this.provider, service("standard"))).isFalse();
	}

	@Test
	void aCheckThatCannotBeAnsweredWithholdsThem() {
		when(this.eligibility.check(PROVIDER, "house-cleaning")).thenThrow(new IllegalStateException("down"));
		assertThat(this.release.mayReceive(this.provider, service("standard"))).isFalse();

		when(this.catalogue.getActiveService("house-cleaning")).thenThrow(new ServiceNotFoundException("house-cleaning"));
		assertThat(this.release.mayReceive(this.provider, service("standard"))).isFalse();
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
