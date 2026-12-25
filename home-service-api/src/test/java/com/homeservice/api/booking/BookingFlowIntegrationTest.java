package com.homeservice.api.booking;

import static com.homeservice.api.booking.BookingFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.billing.InvoiceStatus;
import com.homeservice.api.catalogue.CatalogueAdministration;
import com.homeservice.api.catalogue.ServiceForms;
import com.homeservice.api.pricing.PricingAdministration;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementStatus;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * The booking flow through the published services, against PostgreSQL: a customer's request,
 * reviewed by staff, priced into an offer, sent, revised, expired, withdrawn and accepted. Proves
 * the P1.A1 criteria: a revised offer supersedes the old one and only the latest can be accepted;
 * an expired offer cannot be accepted or paid; acceptance creates exactly one agreement, even when
 * repeated or raced.
 */
@IntegrationTest
class BookingFlowIntegrationTest {

	/** Monday 2 May 2033, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	@Autowired
	CatalogueAdministration catalogue;

	@Autowired
	ServiceForms forms;

	@Autowired
	PricingAdministration pricing;

	@Autowired
	RequestService requests;

	@Autowired
	OfferService offers;

	@Autowired
	AgreementService agreements;

	@Autowired
	Timers timers;

	@Autowired
	OfferExpiryTimerHandler expiryHandler;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TestClock clock;

	BookingFixtures fixtures;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new BookingFixtures(this.catalogue, this.forms, this.pricing, this.requests, this.offers,
				this.jdbc, this.clock).publishService();
	}

	@AfterEach
	void cleanUp() {
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	@Test
	void aSubmittedRequestIsCompleteAndWaitsForAnOffer() {
		RequestView draft = inEthiopia(() -> this.requests.create(this.fixtures.customerId, this.fixtures.serviceCode,
				this.fixtures.details()));
		assertThat(draft.status()).isEqualTo(RequestStatus.DRAFT);

		RequestView submitted = inEthiopia(
				() -> this.requests.submit(this.fixtures.customerId, draft.id(), draft.lockVersion()));

		assertThat(submitted.status()).isEqualTo(RequestStatus.SUBMITTED);
		assertThat(submitted.zoneId()).isEqualTo(BookingFixtures.BOLE_ZONE);
		assertThat(submitted.submittedAt()).isEqualTo(NOW);
		assertThat(submitted.offerExpectedBy()).isAfter(NOW);
		assertThat(submitted.slaKind()).isEqualTo(SlaKind.FIRST_RESPONSE);
	}

	@Test
	void anIncompleteRequestIsNotSubmittedAndEveryProblemIsNamed() {
		RequestView draft = inEthiopia(() -> this.requests.create(this.fixtures.customerId, this.fixtures.serviceCode,
				RequestDetails.NONE));

		assertThatThrownBy(() -> inEthiopia(
				() -> this.requests.submit(this.fixtures.customerId, draft.id(), draft.lockVersion())))
			.isInstanceOfSatisfying(InvalidBookingInputException.class,
					ex -> assertThat(ex.errors()).extracting(InputError::pointer)
						.containsExactlyInAnyOrder("/model", "/form", "/serviceAddress", "/preferredSchedule"));
		assertThat(inEthiopia(() -> this.requests.getOwn(this.fixtures.customerId, draft.id())).status())
			.isEqualTo(RequestStatus.DRAFT);
	}

	@Test
	void anotherCustomersRequestIsNotFound() {
		RequestView draft = inEthiopia(() -> this.requests.create(this.fixtures.customerId, this.fixtures.serviceCode,
				RequestDetails.NONE));

		assertThatThrownBy(() -> inEthiopia(() -> this.requests.getOwn(UUID.randomUUID(), draft.id())))
			.isInstanceOf(RequestNotFoundException.class);
	}

	@Test
	void aSentOfferMovesTheRequestToOfferedAndStartsItsExpiry() {
		OfferView offer = this.fixtures.sentOffer();

		OfferVersionView sent = offer.version(1).orElseThrow();
		assertThat(sent.status()).isEqualTo(OfferStatus.SENT);
		assertThat(sent.sentAt()).isEqualTo(NOW);
		assertThat(sent.expiresAt()).isEqualTo(NOW.plus(Duration.ofHours(24)));
		assertThat(sent.price().quote().total().amount()).isEqualByComparingTo("1110.00");
		assertThat(offer.acceptableVersion()).contains(1);
		assertThat(request(offer).status()).isEqualTo(RequestStatus.OFFERED);
		assertThat(expiryTimer(offer, 1).dueAt()).isEqualTo(sent.expiresAt());
	}

	@Test
	void aRevisedOfferSupersedesTheOldOneAndOnlyTheLatestCanBeAccepted() {
		OfferView first = this.fixtures.sentOffer();

		OfferView revised = this.fixtures.reviseAndSend(first);

		assertThat(revised.version(1).orElseThrow().status()).isEqualTo(OfferStatus.SUPERSEDED);
		assertThat(revised.version(2).orElseThrow().status()).isEqualTo(OfferStatus.SENT);
		assertThat(revised.acceptableVersion()).contains(2);
		assertThatThrownBy(() -> accept(first, 1)).isInstanceOf(BookingStateConflictException.class);
		assertThat(this.fixtures.agreementsOf(first.id())).isZero();

		OfferAcceptanceView accepted = accept(first, 2);

		assertThat(accepted.created()).isTrue();
		assertThat(accepted.offerVersion()).isEqualTo(2);
		assertThat(this.fixtures.agreementsOf(first.id())).isEqualTo(1);
		assertThat(accepted.agreement().offerVersion()).isEqualTo(2);
	}

	@Test
	void aRevisionInDraftLeavesTheSentVersionAcceptableAndIsDiscardedByTheAcceptance() {
		OfferView first = this.fixtures.sentOffer();
		OfferView drafting = inEthiopia(
				() -> this.offers.revise(this.fixtures.staff, first.id(), first.lockVersion(), null));
		assertThat(drafting.draftVersion()).contains(2);

		accept(first, 1);

		OfferView after = inEthiopia(() -> this.offers.getForStaff(this.fixtures.staff, first.id()));
		assertThat(after.version(1).orElseThrow().status()).isEqualTo(OfferStatus.ACCEPTED);
		assertThat(after.version(2).orElseThrow().status()).isEqualTo(OfferStatus.SUPERSEDED);
		assertThat(request(first).status()).isEqualTo(RequestStatus.ACCEPTED);
	}

	@Test
	void acceptanceCreatesTheAgreementAndItsFirstInvoiceOnceAndARepeatReturnsThem() {
		OfferView offer = this.fixtures.sentOffer();

		OfferAcceptanceView first = accept(offer, 1);
		OfferAcceptanceView repeated = accept(offer, 1);

		assertThat(first.created()).isTrue();
		assertThat(repeated.created()).isFalse();
		assertThat(repeated.agreement().id()).isEqualTo(first.agreement().id());
		assertThat(repeated.invoice().id()).isEqualTo(first.invoice().id());
		assertThat(first.agreement().status()).isEqualTo(AgreementStatus.AWAITING_PAYMENT);
		assertThat(first.agreement().agreedPrice().amount()).isEqualByComparingTo("1110.00");
		assertThat(first.invoice().status()).isEqualTo(InvoiceStatus.ISSUED);
		assertThat(first.invoice().total()).isEqualTo(first.agreement().agreedPrice());
		assertThat(first.paymentDueBy()).isEqualTo(offer.version(1).orElseThrow().expiresAt());
		assertThat(this.fixtures.agreementsOf(offer.id())).isEqualTo(1);
		assertThat(this.fixtures.invoicesOf(offer.id())).isEqualTo(1);
		assertThat(inEthiopia(() -> this.agreements.serviceLocation(first.agreement().id()))).isPresent();
		assertThat(timersOf(offer, 1)).allSatisfy(timer -> assertThat(timer.cancelledAt()).isNotNull());
	}

	@Test
	void concurrentAcceptancesOfOneVersionCreateExactlyOneAgreement() throws Exception {
		OfferView offer = this.fixtures.sentOffer();
		int callers = 6;
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(callers);
		List<Future<OfferAcceptanceView>> results = new ArrayList<>();
		try {
			for (int i = 0; i < callers; i++) {
				results.add(pool.submit(() -> {
					start.await();
					return accept(offer, 1);
				}));
			}
			start.countDown();
			List<OfferAcceptanceView> acceptances = new ArrayList<>();
			for (Future<OfferAcceptanceView> result : results) {
				acceptances.add(result.get(60, TimeUnit.SECONDS));
			}

			assertThat(acceptances).filteredOn(OfferAcceptanceView::created).hasSize(1);
			assertThat(acceptances).extracting(acceptance -> acceptance.agreement().id()).containsOnly(
					acceptances.getFirst().agreement().id());
			assertThat(acceptances).extracting(acceptance -> acceptance.invoice().id()).containsOnly(
					acceptances.getFirst().invoice().id());
			assertThat(this.fixtures.agreementsOf(offer.id())).isEqualTo(1);
			assertThat(this.fixtures.invoicesOf(offer.id())).isEqualTo(1);
		}
		finally {
			pool.shutdownNow();
		}
	}

	@Test
	void anOfferPastItsExpiryCannotBeAcceptedEvenBeforeItsTimerRuns() {
		OfferView offer = this.fixtures.sentOffer();
		this.clock.fixAt(offer.version(1).orElseThrow().expiresAt());

		assertThatThrownBy(() -> accept(offer, 1)).isInstanceOfSatisfying(BookingStateConflictException.class,
				ex -> assertThat(ex.reason()).isEqualTo("guard before-expiry"));
		assertThat(this.fixtures.agreementsOf(offer.id())).isZero();
		assertThat(this.fixtures.invoicesOf(offer.id())).isZero();
	}

	@Test
	void anExpiredOfferCannotBeAcceptedOrPaid() {
		OfferView offer = this.fixtures.sentOffer();
		Timer timer = expiryTimer(offer, 1);
		this.clock.fixAt(timer.dueAt());

		inEthiopia(() -> {
			this.expiryHandler.handle(timer);
			return null;
		});

		OfferView expired = inEthiopia(() -> this.offers.getOwn(this.fixtures.customerId, offer.id()));
		assertThat(expired.version(1).orElseThrow().status()).isEqualTo(OfferStatus.EXPIRED);
		assertThat(expired.acceptableVersion()).isEmpty();
		assertThat(request(offer).status()).isEqualTo(RequestStatus.EXPIRED);
		assertThatThrownBy(() -> accept(offer, 1)).isInstanceOf(BookingStateConflictException.class);
		// Nothing can be paid: payment is of an invoice, and an offer has one only once accepted.
		assertThat(this.fixtures.agreementsOf(offer.id())).isZero();
		assertThat(this.fixtures.invoicesOf(offer.id())).isZero();
		assertThat(this.agreements).satisfies(service -> assertThat(inEthiopia(() -> service.findByOfferId(offer.id())))
			.isEmpty());
	}

	@Test
	void theExpiryTimerLeavesAVersionDecidedBeforeItRuns() {
		OfferView offer = this.fixtures.sentOffer();
		Timer timer = expiryTimer(offer, 1);
		accept(offer, 1);
		this.clock.fixAt(timer.dueAt());

		boolean expired = inEthiopia(() -> this.offers.expire(timer.target().id()));

		assertThat(expired).isFalse();
		assertThat(inEthiopia(() -> this.offers.getOwn(this.fixtures.customerId, offer.id())).version(1)
			.orElseThrow()
			.status()).isEqualTo(OfferStatus.ACCEPTED);
	}

	@Test
	void anExpiredOfferCanBeRevisedAndTheRevisionAccepted() {
		OfferView offer = this.fixtures.sentOffer();
		Timer timer = expiryTimer(offer, 1);
		this.clock.fixAt(timer.dueAt());
		inEthiopia(() -> this.offers.expire(timer.target().id()));
		OfferView current = inEthiopia(() -> this.offers.getForStaff(this.fixtures.staff, offer.id()));

		OfferView revised = this.fixtures.reviseAndSend(current);

		assertThat(revised.acceptableVersion()).contains(2);
		assertThat(accept(offer, 2).created()).isTrue();
	}

	@Test
	void aRejectedOfferReturnsTheRequestToReview() {
		OfferView offer = this.fixtures.sentOffer();

		OfferView rejected = inEthiopia(
				() -> this.offers.reject(this.fixtures.customerId, offer.id(), 1, "Fake reason: too late in the day"));

		assertThat(rejected.version(1).orElseThrow().status()).isEqualTo(OfferStatus.REJECTED);
		assertThat(rejected.version(1).orElseThrow().rejectionReason()).isEqualTo("Fake reason: too late in the day");
		assertThat(request(offer).status()).isEqualTo(RequestStatus.UNDER_REVIEW);
		assertThat(request(offer).slaKind()).isEqualTo(SlaKind.QUOTE);
		assertThatThrownBy(() -> accept(offer, 1)).isInstanceOf(BookingStateConflictException.class);
	}

	@Test
	void aWithdrawnRequestWithdrawsItsOfferAndCannotBeAccepted() {
		OfferView offer = this.fixtures.sentOffer();
		RequestView request = request(offer);

		RequestView withdrawn = inEthiopia(() -> this.requests.withdraw(this.fixtures.customerId, request.id(),
				request.lockVersion(), null));

		assertThat(withdrawn.status()).isEqualTo(RequestStatus.WITHDRAWN);
		assertThat(withdrawn.slaKind()).isNull();
		OfferView after = inEthiopia(() -> this.offers.getOwn(this.fixtures.customerId, offer.id()));
		assertThat(after.version(1).orElseThrow().status()).isEqualTo(OfferStatus.WITHDRAWN);
		assertThat(timersOf(offer, 1)).allSatisfy(timer -> assertThat(timer.cancelledAt()).isNotNull());
		assertThatThrownBy(() -> accept(offer, 1)).isInstanceOf(BookingStateConflictException.class);
	}

	@Test
	void staffWithdrawingTheSentVersionReturnTheRequestToReview() {
		OfferView offer = this.fixtures.sentOffer();

		OfferView withdrawn = inEthiopia(() -> this.offers.withdraw(this.fixtures.staff, offer.id(),
				offer.lockVersion(), 1, "Fake internal reason", "Fake message: the price changed"));

		assertThat(withdrawn.version(1).orElseThrow().status()).isEqualTo(OfferStatus.WITHDRAWN);
		assertThat(withdrawn.version(1).orElseThrow().withdrawalMessage()).isEqualTo("Fake message: the price changed");
		assertThat(request(offer).status()).isEqualTo(RequestStatus.UNDER_REVIEW);
	}

	@Test
	void aStaleLockVersionIsAConcurrentChange() {
		OfferView offer = this.fixtures.sentOffer();

		assertThatThrownBy(() -> inEthiopia(() -> this.offers.revise(this.fixtures.staff, offer.id(),
				offer.lockVersion() - 1, null)))
			.isInstanceOf(org.springframework.dao.OptimisticLockingFailureException.class);
	}

	@Test
	void anOfferKindMustFitTheRequestedModel() {
		RequestView request = this.fixtures.requestUnderReview();
		OfferDraft plan = new OfferDraft("regular", com.homeservice.api.scheduling.agreement.AgreementKind.PLACEMENT,
				new com.homeservice.api.scheduling.agreement.ScheduleRule.Weekly(this.fixtures.visit().startsOn(), null,
						java.util.Set.of(java.time.DayOfWeek.MONDAY), java.time.LocalTime.of(9, 0),
						Duration.ofHours(4), 1),
				null, java.util.Set.of(), ProviderArrangement.TO_BE_ASSIGNED, null);

		assertThatThrownBy(() -> inEthiopia(() -> this.offers.create(this.fixtures.staff, request.id(), plan)))
			.isInstanceOfSatisfying(InvalidBookingInputException.class,
					ex -> assertThat(ex.errors()).extracting(InputError::pointer).contains("/agreementKind"));
	}

	private OfferAcceptanceView accept(OfferView offer, int version) {
		return inEthiopia(() -> this.offers.accept(this.fixtures.customerId, offer.id(), version));
	}

	private RequestView request(OfferView offer) {
		return inEthiopia(() -> this.requests.getOwn(this.fixtures.customerId, offer.requestId()));
	}

	private UUID versionId(OfferView offer, int number) {
		return this.jdbc.sql("SELECT id FROM offer_versions WHERE offer_id = :offer AND number = :number")
			.params(Map.of("offer", offer.id(), "number", number))
			.query(UUID.class)
			.single();
	}

	private List<Timer> timersOf(OfferView offer, int number) {
		return inEthiopia(() -> this.timers
			.findByTarget(TimerTarget.of(BookingRecords.OFFER_VERSION, versionId(offer, number))));
	}

	private Timer expiryTimer(OfferView offer, int number) {
		List<Timer> found = timersOf(offer, number);
		assertThat(found).singleElement().satisfies(timer -> {
			assertThat(timer.action()).isEqualTo(BookingRecords.EXPIRE_ACTION);
			assertThat(timer.idempotencyKey()).isEqualTo(BookingRecords.expiryKey(offer.id(), number));
		});
		return found.getFirst();
	}

}
