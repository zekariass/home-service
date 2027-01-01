package com.homeservice.api.fulfilment;

import static com.homeservice.api.fulfilment.FulfilmentTestData.ETHIOPIA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.assignment.AssignmentRole;
import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.scheduling.agreement.OccurrenceNotFoundException;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.time.TestClock;

/**
 * The customer's visit view, completion photo consent and completion confirmation, and the
 * provider's day list (P1.E1b; fulfilment.yaml getMyVisit, setMyCompletionPhotoConsent,
 * confirmMyVisitCompletion, getMyVisitCompletion, listMyProviderVisits; Design §6.1 steps 14 and 15,
 * §6.5). The test profile configures the test agreements' service for completion photos.
 */
@IntegrationTest
class CustomerVisitIntegrationTest {

	/** Wednesday 1 June 2033, 09:00 in Addis Ababa. */
	static final Instant START = Instant.parse("2033-06-01T06:00:00Z");

	static final Duration LENGTH = Duration.ofHours(3);

	@Autowired
	ApplicationContext context;

	@Autowired
	CustomerVisitService customerVisits;

	@Autowired
	ProviderVisitService providerVisits;

	@Autowired
	StaffVisitService staffVisits;

	@Autowired
	TestClock clock;

	FulfilmentTestData data;

	UUID customer;

	UUID payer;

	UUID recipient;

	UUID leadAccount;

	UUID helperAccount;

	UUID own;

	UUID gift;

	@BeforeEach
	void setUp() {
		this.data = new FulfilmentTestData(this.context);
		this.clock.fixAt(START.minus(Duration.ofDays(2)));
		this.customer = UuidV7.next();
		this.payer = UuidV7.next();
		this.recipient = UuidV7.next();
		this.leadAccount = UuidV7.next();
		this.helperAccount = UuidV7.next();
		UUID lead = this.data.provider(this.leadAccount, "Lead");
		UUID helper = this.data.provider(this.helperAccount, "Helper");
		this.own = this.data.occurrence(this.customer, this.customer, START, LENGTH);
		this.data.team(this.own, lead, helper);
		this.data.confirm(this.own);
		this.gift = this.data.occurrence(this.payer, this.recipient, START, LENGTH);
		this.data.team(this.gift, lead);
		this.data.confirm(this.gift);
	}

	@AfterEach
	void tearDown() {
		this.data.deleteAll();
		this.clock.useSystemTime();
	}

	@Test
	void theVisitShowsItsProgressToItsPayerAndRecipientOnly() {
		at(START.minus(Duration.ofHours(1)));
		CustomerVisitView confirmed = inMarket(() -> this.customerVisits.visit(this.customer, this.own));
		assertThat(confirmed.occurrenceStatus()).isEqualTo(OccurrenceStatus.PROVIDER_CONFIRMED);
		assertThat(confirmed.providers()).containsExactly(new CustomerVisitView.Provider("Lead", AssignmentRole.LEAD),
				new CustomerVisitView.Provider("Helper", AssignmentRole.HELPER));
		assertThat(confirmed.checkIn()).isNull();
		assertThat(confirmed.completedAt()).isNull();
		assertThat(confirmed.photoConsent()).isEqualTo(StaffVisitView.PhotoConsent.NONE);
		assertThat(confirmed.rating()).isEqualTo(new CustomerVisitView.RatingState(false, false, null,
				List.of("punctuality", "quality", "conduct")));
		assertThat(inMarket(() -> this.customerVisits.visit(this.payer, this.gift)).providers()).hasSize(1);
		assertThat(inMarket(() -> this.customerVisits.visit(this.recipient, this.gift)).providers()).hasSize(1);
		assertThatThrownBy(() -> inMarket(() -> this.customerVisits.visit(UuidV7.next(), this.own)))
			.isInstanceOf(OccurrenceNotFoundException.class);
		assertThatThrownBy(() -> inMarket(() -> this.customerVisits.visit(this.payer, this.own)))
			.isInstanceOf(OccurrenceNotFoundException.class);

		Instant completedAt = START.plus(LENGTH);
		this.data.complete(this.own, completedAt);
		at(completedAt.plus(Duration.ofHours(1)));
		CustomerVisitView completed = inMarket(() -> this.customerVisits.visit(this.customer, this.own));
		assertThat(completed.completedAt()).isEqualTo(completedAt);
		assertThat(completed.rating().canRate()).isTrue();
		assertThat(completed.rating().rateBy()).isEqualTo(completedAt.plus(Duration.ofDays(14)));
		// The payer of a gift never rates it.
		this.data.complete(this.gift, completedAt);
		assertThat(inMarket(() -> this.customerVisits.visit(this.payer, this.gift)).rating().canRate()).isFalse();
		assertThat(inMarket(() -> this.customerVisits.visit(this.recipient, this.gift)).rating().canRate()).isTrue();
	}

	@Test
	void theRecipientGrantsConsentAndARefusalByEitherWins() {
		at(START.minus(Duration.ofHours(3)));
		StaffVisitView.PhotoConsent granted = inMarket(
				() -> this.customerVisits.setPhotoConsent(this.recipient, this.gift, true));
		assertThat(granted).isEqualTo(new StaffVisitView.PhotoConsent(true, START.minus(Duration.ofHours(3))));
		// The same value again changes nothing.
		at(START.minus(Duration.ofHours(2)));
		assertThat(inMarket(() -> this.customerVisits.setPhotoConsent(this.recipient, this.gift, true)))
			.isEqualTo(granted);
		// The payer of a gift can refuse, never grant; the refusal wins over the recipient's grant.
		assertThatThrownBy(() -> inMarket(() -> this.customerVisits.setPhotoConsent(this.payer, this.gift, true)))
			.isInstanceOf(AccessNotPermittedException.class);
		StaffVisitView.PhotoConsent refused = inMarket(
				() -> this.customerVisits.setPhotoConsent(this.payer, this.gift, false));
		assertThat(refused).isEqualTo(new StaffVisitView.PhotoConsent(false, START.minus(Duration.ofHours(2))));
		at(START.minus(Duration.ofHours(1)));
		assertThat(inMarket(() -> this.customerVisits.setPhotoConsent(this.recipient, this.gift, true)).granted())
			.isFalse();
		assertThat(inMarket(() -> this.staffVisits.get(this.gift)).photoConsent().granted()).isFalse();

		// Own visit: granted, then withdrawn; after completion it can only be refused.
		assertThat(inMarket(() -> this.customerVisits.setPhotoConsent(this.customer, this.own, true)).granted())
			.isTrue();
		assertThat(inMarket(() -> this.staffVisits.get(this.own)).photoConsent().granted()).isTrue();
		this.data.complete(this.own, START.plus(LENGTH));
		assertThatThrownBy(() -> inMarket(() -> this.customerVisits.setPhotoConsent(this.customer, this.own, true)))
			.isInstanceOf(FulfilmentStateConflictException.class);
		assertThat(inMarket(() -> this.customerVisits.setPhotoConsent(this.customer, this.own, false)).granted())
			.isFalse();
	}

	@Test
	void theRecipientConfirmsACompletedVisitOnce() {
		at(START.plus(LENGTH));
		assertThatThrownBy(() -> inMarket(() -> this.customerVisits.confirmCompletion(this.customer, this.own)))
			.isInstanceOf(FulfilmentStateConflictException.class);
		assertThatThrownBy(() -> inMarket(() -> this.customerVisits.completion(this.customer, this.own)))
			.isInstanceOf(FulfilmentStateConflictException.class);
		Instant completedAt = START.plus(LENGTH);
		this.data.complete(this.own, completedAt);
		this.data.complete(this.gift, completedAt);
		at(completedAt.plus(Duration.ofMinutes(30)));
		assertThatThrownBy(() -> inMarket(() -> this.customerVisits.confirmCompletion(this.payer, this.gift)))
			.isInstanceOf(AccessNotPermittedException.class);
		CustomerVisitView confirmed = inMarket(() -> this.customerVisits.confirmCompletion(this.customer, this.own));
		assertThat(confirmed.completionConfirmedAt()).isEqualTo(completedAt.plus(Duration.ofMinutes(30)));
		assertThat(confirmed.occurrenceStatus()).isEqualTo(OccurrenceStatus.COMPLETED);
		at(completedAt.plus(Duration.ofHours(2)));
		assertThat(inMarket(() -> this.customerVisits.confirmCompletion(this.customer, this.own)).completionConfirmedAt())
			.isEqualTo(confirmed.completionConfirmedAt());
		CustomerVisitCompletionView report = inMarket(() -> this.customerVisits.completion(this.customer, this.own));
		assertThat(report.completedAt()).isEqualTo(completedAt);
		assertThat(report.confirmedAt()).isEqualTo(confirmed.completionConfirmedAt());
		assertThat(inMarket(() -> this.staffVisits.get(this.own)).completion().customerConfirmedAt())
			.isEqualTo(confirmed.completionConfirmedAt());
		// The payer of a gift reads the report too (it has no photos).
		assertThat(inMarket(() -> this.customerVisits.completion(this.payer, this.gift)).confirmedAt()).isNull();
	}

	@Test
	void theProviderListsTheirVisitsOfADay() {
		at(START.minus(Duration.ofHours(2)));
		LocalDate day = LocalDate.parse("2033-06-01");
		assertThat(inMarket(() -> this.providerVisits.list(this.leadAccount, day)))
			.extracting(ProviderVisitView::occurrenceId)
			.containsExactlyInAnyOrder(this.own, this.gift);
		assertThat(inMarket(() -> this.providerVisits.list(this.helperAccount, day)))
			.extracting(ProviderVisitView::occurrenceId)
			.containsExactly(this.own);
		// Today in the market's time zone by default.
		assertThat(inMarket(() -> this.providerVisits.list(this.helperAccount, null))).hasSize(1);
		assertThat(inMarket(() -> this.providerVisits.list(this.leadAccount, day.plusDays(1)))).isEmpty();
		assertThat(inMarket(() -> this.providerVisits.list(UuidV7.next(), day))).isEmpty();
	}

	private void at(Instant instant) {
		this.clock.fixAt(instant);
	}

	private <T> T inMarket(Supplier<T> action) {
		return MarketScope.call(ETHIOPIA, action::get);
	}

}
