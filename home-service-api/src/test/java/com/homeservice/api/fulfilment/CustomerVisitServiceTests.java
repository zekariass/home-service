package com.homeservice.api.fulfilment;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import com.homeservice.api.assignment.StaffingService;
import com.homeservice.api.fulfilment.persistence.CheckInRepository;
import com.homeservice.api.fulfilment.persistence.PhotoConsentRepository;
import com.homeservice.api.fulfilment.persistence.RatingRepository;
import com.homeservice.api.fulfilment.persistence.VisitRepository;
import com.homeservice.api.scheduling.agreement.AgreedServiceView;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceView;

/**
 * Granting completion photo consent fails closed (fulfilment.yaml COMPLETION AND EVIDENCE, Q9): for a
 * service the market has not configured for photos, and for an enhanced-safeguarding service even
 * when it is configured, before anything is written.
 */
class CustomerVisitServiceTests {

	static final UUID CUSTOMER = UUID.fromString("01a2b000-0000-7000-8000-0000000e1b21");

	static final UUID OCCURRENCE = UUID.fromString("01a2b000-0000-7000-8000-0000000e1b22");

	static final UUID AGREEMENT = UUID.fromString("01a2b000-0000-7000-8000-0000000e1b23");

	final AgreementService agreements = mock(AgreementService.class);

	final VisitRecipients recipients = mock(VisitRecipients.class);

	final VisitSettings settings = mock(VisitSettings.class);

	final FulfilmentProperties.Market market = mock(FulfilmentProperties.Market.class);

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
		when(this.settings.current()).thenReturn(this.market);
		this.service = new CustomerVisitService(this.agreements, mock(VisitRepository.class),
				mock(CheckInRepository.class), mock(CheckInCodes.class), this.settings, this.recipients,
				mock(StaffingService.class), this.consents, mock(RatingRepository.class),
				Clock.fixed(Instant.parse("2033-06-01T03:00:00Z"), ZoneOffset.UTC), this.transactions);
	}

	@Test
	void aServiceNotConfiguredForPhotosGetsNoConsent() {
		when(this.market.completionPhotoServices()).thenReturn(List.of());
		agreedService("standard");
		assertThatThrownBy(() -> this.service.setPhotoConsent(CUSTOMER, OCCURRENCE, true))
			.isInstanceOf(FulfilmentStateConflictException.class);
		verifyNoInteractions(this.consents);
	}

	@Test
	void anEnhancedSafeguardingServiceNeverGetsConsentEvenWhenConfigured() {
		when(this.market.completionPhotoServices()).thenReturn(List.of("example-care"));
		agreedService(CustomerVisitService.ENHANCED_SAFEGUARDING_TIER);
		assertThatThrownBy(() -> this.service.setPhotoConsent(CUSTOMER, OCCURRENCE, true))
			.isInstanceOf(FulfilmentStateConflictException.class);
		verifyNoInteractions(this.consents);
	}

	@Test
	void anAgreementWithoutItsServiceGetsNoConsent() {
		when(this.market.completionPhotoServices()).thenReturn(List.of("example-care"));
		when(this.agreements.agreedService(AGREEMENT)).thenReturn(Optional.empty());
		assertThatThrownBy(() -> this.service.setPhotoConsent(CUSTOMER, OCCURRENCE, true))
			.isInstanceOf(FulfilmentStateConflictException.class);
		verifyNoInteractions(this.consents);
	}

	private void agreedService(String riskTierCode) {
		when(this.agreements.agreedService(AGREEMENT)).thenReturn(Optional
			.of(new AgreedServiceView(AGREEMENT, "example-care", "standard", riskTierCode, Instant.EPOCH)));
	}

}
