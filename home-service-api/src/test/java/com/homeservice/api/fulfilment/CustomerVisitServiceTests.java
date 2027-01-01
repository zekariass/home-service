package com.homeservice.api.fulfilment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import com.homeservice.api.assignment.StaffingService;
import com.homeservice.api.catalogue.CatalogueService;
import com.homeservice.api.catalogue.RiskTierView;
import com.homeservice.api.catalogue.ServiceNotFoundException;
import com.homeservice.api.catalogue.ServiceView;
import com.homeservice.api.fulfilment.persistence.CheckInRepository;
import com.homeservice.api.fulfilment.persistence.PhotoConsentRepository;
import com.homeservice.api.fulfilment.persistence.RatingRepository;
import com.homeservice.api.fulfilment.persistence.VisitRepository;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.markets.MarketView;
import com.homeservice.api.scheduling.agreement.AgreedServiceView;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceView;

/**
 * Granting completion photo consent fails closed (fulfilment.yaml COMPLETION AND EVIDENCE, Q9): for a
 * service the market has not configured for photos, and, even when it is configured, for any risk
 * tier not on the allow-list, as agreed or as the catalogue has it now (enhanced-safeguarding, a tier
 * the backend does not know, a service reclassified since the agreement, a service no longer active),
 * before anything is written.
 */
class CustomerVisitServiceTests {

	static final UUID CUSTOMER = UUID.fromString("01a2b000-0000-7000-8000-0000000e1b21");

	static final UUID OCCURRENCE = UUID.fromString("01a2b000-0000-7000-8000-0000000e1b22");

	static final UUID AGREEMENT = UUID.fromString("01a2b000-0000-7000-8000-0000000e1b23");

	/** The test's allow-list of tiers that may have photos (the configuration's ILLUSTRATIVE one). */
	static final Set<String> ALLOWED_TIERS = Set.of("standard");

	final AgreementService agreements = mock(AgreementService.class);

	final VisitRecipients recipients = mock(VisitRecipients.class);

	final FulfilmentProperties properties = mock(FulfilmentProperties.class);

	final FulfilmentProperties.Market market = mock(FulfilmentProperties.Market.class);

	final CatalogueService catalogue = mock(CatalogueService.class);

	final PhotoConsentRepository consents = mock(PhotoConsentRepository.class);

	final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);

	CustomerVisitService service;

	@BeforeEach
	void setUp() {
		OccurrenceView occurrence = mock(OccurrenceView.class);
		when(occurrence.agreementId()).thenReturn(AGREEMENT);
		when(occurrence.status()).thenReturn(OccurrenceStatus.PROVIDER_CONFIRMED);
		AgreementView agreement = mock(AgreementView.class);
		when(agreement.recipientCustomerId()).thenReturn(CUSTOMER);
		when(agreement.payerCustomerId()).thenReturn(CUSTOMER);
		when(this.agreements.occurrence(OCCURRENCE)).thenReturn(occurrence);
		when(this.agreements.get(AGREEMENT)).thenReturn(agreement);
		when(this.recipients.codeRecipient(any())).thenReturn(Optional.of(CUSTOMER));
		MarketView marketView = mock(MarketView.class);
		when(marketView.code()).thenReturn("XX");
		MarketService markets = mock(MarketService.class);
		when(markets.currentMarket()).thenReturn(marketView);
		when(this.properties.market("XX")).thenReturn(this.market);
		when(this.properties.completionPhotoRiskTierCodes()).thenReturn(ALLOWED_TIERS);
		when(this.consents.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
		this.service = new CustomerVisitService(this.agreements, mock(VisitRepository.class),
				mock(CheckInRepository.class), mock(CheckInCodes.class), new VisitSettings(this.properties, markets),
				this.recipients, mock(StaffingService.class), this.consents, mock(RatingRepository.class),
				this.catalogue, Clock.fixed(Instant.parse("2033-06-01T03:00:00Z"), ZoneOffset.UTC),
				this.transactions);
	}

	@Test
	void aConfiguredServiceOfAnAllowedTierGetsConsent() {
		when(this.market.completionPhotoServiceCategories()).thenReturn(List.of("cleaning"));
		agreedService("standard", "standard");
		assertThat(this.service.setPhotoConsent(CUSTOMER, OCCURRENCE, true).granted()).isTrue();
	}

	@Test
	void aServiceNotConfiguredForPhotosGetsNoConsent() {
		when(this.market.completionPhotoServiceCategories()).thenReturn(List.of());
		agreedService("standard", "standard");
		refused();
	}

	@Test
	void aStandardServiceOutsideTheConfiguredCategoriesGetsNoConsent() {
		// Q9 decided photos for cleaning: a standard-tier service of another category has none.
		when(this.market.completionPhotoServiceCategories()).thenReturn(List.of("cleaning"));
		agreedService("standard", "standard", "gardening");
		refused();
	}

	@Test
	void anEnhancedSafeguardingServiceNeverGetsConsentEvenWhenConfigured() {
		when(this.market.completionPhotoServiceCategories()).thenReturn(List.of("cleaning"));
		agreedService("enhanced-safeguarding", "enhanced-safeguarding");
		refused();
	}

	@Test
	void aTierTheBackendDoesNotKnowIsTreatedAsEnhanced() {
		when(this.market.completionPhotoServiceCategories()).thenReturn(List.of("cleaning"));
		agreedService("tier-added-later", "tier-added-later");
		refused();
	}

	@Test
	void aServiceReclassifiedSinceTheAgreementGetsNoConsent() {
		when(this.market.completionPhotoServiceCategories()).thenReturn(List.of("cleaning"));
		// Agreed as standard; the catalogue has moved the service to the enhanced tier since.
		agreedService("standard", "enhanced-safeguarding");
		refused();
	}

	@Test
	void aServiceNoLongerActiveGetsNoConsent() {
		when(this.market.completionPhotoServiceCategories()).thenReturn(List.of("cleaning"));
		agreedService("standard", "standard");
		when(this.catalogue.getActiveService("example-clean")).thenThrow(new ServiceNotFoundException("example-clean"));
		refused();
	}

	@Test
	void anAgreementWithoutItsServiceGetsNoConsent() {
		when(this.market.completionPhotoServiceCategories()).thenReturn(List.of("cleaning"));
		when(this.agreements.agreedService(AGREEMENT)).thenReturn(Optional.empty());
		refused();
	}

	private void refused() {
		assertThatThrownBy(() -> this.service.setPhotoConsent(CUSTOMER, OCCURRENCE, true))
			.isInstanceOf(FulfilmentStateConflictException.class);
		verify(this.consents, never()).saveAndFlush(any());
	}

	/** The agreed service, with its tier as recorded and as the catalogue has it now. */
	private void agreedService(String recordedTierCode, String currentTierCode) {
		agreedService(recordedTierCode, currentTierCode, "cleaning");
	}

	/** As above, with the service's current catalogue category. */
	private void agreedService(String recordedTierCode, String currentTierCode, String categoryCode) {
		when(this.agreements.agreedService(AGREEMENT)).thenReturn(Optional
			.of(new AgreedServiceView(AGREEMENT, "example-clean", "standard", recordedTierCode, Instant.EPOCH)));
		ServiceView current = mock(ServiceView.class);
		when(current.categoryCode()).thenReturn(categoryCode);
		when(current.riskTier()).thenReturn(new RiskTierView(UUID.randomUUID(), currentTierCode, List.of()));
		when(this.catalogue.getActiveService("example-clean")).thenReturn(current);
	}

}
