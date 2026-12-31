package com.homeservice.api.booking;

import static com.homeservice.api.booking.BookingFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.billing.InvoiceStatus;
import com.homeservice.api.catalogue.CatalogueAdministration;
import com.homeservice.api.catalogue.ServiceForms;
import com.homeservice.api.pricing.PricingAdministration;
import com.homeservice.api.scheduling.agreement.AgreedServiceView;
import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementStatus;
import com.homeservice.api.scheduling.agreement.JobCardView;
import com.homeservice.api.scheduling.agreement.ScheduleRule;
import com.homeservice.api.scheduling.policy.PolicyKind;
import com.homeservice.api.shared.id.UuidV7;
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
	TransactionTemplate transactions;

	@Autowired
	ConfigVersions configVersions;

	@Autowired
	List<ConfigType> configTypes;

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
		// The timer must not run: the background scheduler would otherwise expire the version as
		// soon as the clock reaches its due time, and the guard would not be what refuses it.
		assertThat(inEthiopia(() -> this.timers.cancel(TimerTarget.of(BookingRecords.OFFER_VERSION,
				versionId(offer, 1)), BookingRecords.EXPIRE_ACTION))).isEqualTo(1);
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

	@Test
	void anotherCustomerCannotSeeListAcceptOrRejectAnOffer() {
		OfferView offer = this.fixtures.sentOffer();
		UUID stranger = UuidV7.next();

		assertThatThrownBy(() -> inEthiopia(() -> this.offers.getOwn(stranger, offer.id())))
			.isInstanceOf(OfferNotFoundException.class);
		assertThatThrownBy(() -> inEthiopia(() -> this.offers.listOwn(stranger, offer.requestId())))
			.isInstanceOf(RequestNotFoundException.class);
		assertThatThrownBy(() -> inEthiopia(() -> this.offers.accept(stranger, offer.id(), 1)))
			.isInstanceOf(OfferNotFoundException.class);
		assertThatThrownBy(() -> inEthiopia(() -> this.offers.reject(stranger, offer.id(), 1, null)))
			.isInstanceOf(OfferNotFoundException.class);

		assertThat(this.fixtures.agreementsOf(offer.id())).isZero();
		OfferView own = inEthiopia(() -> this.offers.getOwn(this.fixtures.customerId, offer.id()));
		assertThat(own.version(1).orElseThrow().status()).isEqualTo(OfferStatus.SENT);
		assertThat(inEthiopia(() -> this.offers.listOwn(this.fixtures.customerId, offer.requestId()))).hasSize(1);
	}

	@Test
	void aSentOfferExpiresAtTheLatestWhenItsFirstVisitStarts() {
		// The visit starts tomorrow at 08:00 in Addis Ababa, before the 24-hour payment window ends.
		Instant visitStart = Instant.parse("2033-05-03T05:00:00Z");
		OfferView offer = sendWithVisit(LocalDate.of(2033, 5, 3), LocalTime.of(8, 0));

		OfferVersionView sent = offer.version(1).orElseThrow();
		assertThat(sent.expiresAt()).isEqualTo(visitStart).isBefore(NOW.plus(Duration.ofHours(24)));
		assertThat(expiryTimer(offer, 1).dueAt()).isEqualTo(visitStart);
	}

	@Test
	void theCustomerIsNeverShownALaterPaymentDeadlineThanTheFirstInvoicesDueTime() {
		// The reviewer's probe: billing makes the first invoice due when the visit starts.
		OfferView offer = sendWithVisit(LocalDate.of(2033, 5, 3), LocalTime.of(8, 0));

		OfferAcceptanceView accepted = accept(offer, 1);

		assertThat(accepted.invoice().dueAt()).isEqualTo(Instant.parse("2033-05-03T05:00:00Z"));
		assertThat(accepted.paymentDueBy()).isEqualTo(accepted.invoice().dueAt());
		assertThat(accepted.paymentDueBy()).isBeforeOrEqualTo(offer.version(1).orElseThrow().expiresAt());
	}

	@Test
	void theExpiryTimerGivesWayToAnAcceptanceHoldingTheRequestAndRetriesLater() throws Exception {
		OfferView offer = this.fixtures.sentOffer();
		Timer timer = expiryTimer(offer, 1);
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			// Holds the request's row lock as an acceptance does, until released.
			Future<?> holder = pool.submit(() -> this.transactions.executeWithoutResult(status -> {
				this.jdbc.sql("SELECT id FROM service_requests WHERE id = :id FOR NO KEY UPDATE")
					.param("id", offer.requestId())
					.query(UUID.class)
					.single();
				locked.countDown();
				try {
					release.await(60, TimeUnit.SECONDS);
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
			}));
			assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();

			Future<?> expiry = pool.submit(() -> inEthiopia(() -> {
				this.expiryHandler.handle(timer);
				return null;
			}));

			// It fails at once instead of waiting for the lock (which deadlocked with the
			// acceptance's cancelling of this timer), so the timer retries later.
			assertThatThrownBy(() -> expiry.get(10, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
				.hasCauseInstanceOf(PessimisticLockingFailureException.class);
			release.countDown();
			holder.get(30, TimeUnit.SECONDS);
		}
		finally {
			release.countDown();
			pool.shutdownNow();
		}

		OfferAcceptanceView accepted = accept(offer, 1);
		assertThat(accepted.created()).isTrue();

		this.clock.fixAt(timer.dueAt());
		inEthiopia(() -> {
			this.expiryHandler.handle(timer);
			return null;
		});
		assertThat(inEthiopia(() -> this.offers.getOwn(this.fixtures.customerId, offer.id())).version(1)
			.orElseThrow()
			.status()).isEqualTo(OfferStatus.ACCEPTED);
	}

	@Test
	void sendingADraftStoresNoPriceSnapshotOfItsOwn() {
		RequestView request = this.fixtures.requestUnderReview();
		OfferView drafted = inEthiopia(() -> this.offers.create(this.fixtures.staff, request.id(),
				this.fixtures.draft()));
		int before = snapshotsOfService();

		OfferView sent = inEthiopia(() -> this.offers.send(this.fixtures.staff, drafted.id(), drafted.lockVersion(), 1));

		assertThat(snapshotsOfService()).isEqualTo(before);
		assertThat(sent.version(1).orElseThrow().price().id())
			.isEqualTo(drafted.version(1).orElseThrow().price().id());
	}

	@Test
	void aDraftPricedBeforeThePoliciesChangedIsNotSentUntilItIsUpdated() {
		RequestView request = this.fixtures.requestUnderReview();
		OfferView drafted = inEthiopia(() -> this.offers.create(this.fixtures.staff, request.id(),
				this.fixtures.draft()));
		assertThat(drafted.version(1).orElseThrow().policies()).isEmpty();
		publishOvertimePolicy("PT30M");

		assertThatThrownBy(() -> inEthiopia(
				() -> this.offers.send(this.fixtures.staff, drafted.id(), drafted.lockVersion(), 1)))
			.isInstanceOfSatisfying(BookingStateConflictException.class,
					ex -> assertThat(ex.reason()).isEqualTo(OfferService.POLICIES_CHANGED));
		OfferView unchanged = inEthiopia(() -> this.offers.getForStaff(this.fixtures.staff, drafted.id()));
		assertThat(unchanged.version(1).orElseThrow().status()).isEqualTo(OfferStatus.DRAFT);

		OfferView updated = inEthiopia(() -> this.offers.updateDraft(this.fixtures.staff, drafted.id(),
				unchanged.lockVersion(), 1, this.fixtures.draft()));
		assertThat(updated.version(1).orElseThrow().policies()).hasSize(1);
		OfferView sent = inEthiopia(() -> this.offers.send(this.fixtures.staff, drafted.id(), updated.lockVersion(), 1));
		assertThat(sent.version(1).orElseThrow().status()).isEqualTo(OfferStatus.SENT);
	}

	@Test
	void anOfferWhosePoliciesChangedAfterItWasSentIsNotAccepted() {
		publishOvertimePolicy("PT30M");
		OfferView offer = this.fixtures.sentOffer();
		assertThat(offer.version(1).orElseThrow().policies()).hasSize(1);
		publishOvertimePolicy("PT15M");

		assertThatThrownBy(() -> accept(offer, 1)).isInstanceOfSatisfying(BookingStateConflictException.class,
				ex -> assertThat(ex.reason()).isEqualTo(OfferService.POLICIES_CHANGED));
		assertThat(this.fixtures.agreementsOf(offer.id())).isZero();
		assertThat(this.fixtures.invoicesOf(offer.id())).isZero();
	}

	@Test
	void theDatabaseRefusesASecondSentOrAcceptedVersionOfAnOffer() {
		OfferView offer = this.fixtures.sentOffer();
		UUID sent = versionId(offer, 1);

		assertThatThrownBy(() -> copyVersion(sent)).isInstanceOf(DataIntegrityViolationException.class)
			.hasMessageContaining("offer_versions_one_sent");

		accept(offer, 1);

		assertThatThrownBy(() -> copyVersion(sent)).isInstanceOf(DataIntegrityViolationException.class)
			.hasMessageContaining("offer_versions_one_accepted");
	}

	@Test
	void aCustomersOwnReasonsStayOnTheBookingRecordAndNeverInTheHistory() {
		OfferView offer = this.fixtures.sentOffer();
		String rejection = "Fake reason: the time does not suit us";
		inEthiopia(() -> this.offers.reject(this.fixtures.customerId, offer.id(), 1, rejection));
		RequestView request = request(offer);
		String withdrawal = "Fake reason: no longer needed";

		inEthiopia(() -> this.requests.withdraw(this.fixtures.customerId, request.id(), request.lockVersion(),
				withdrawal));

		assertThat(historyReasons(versionId(offer, 1))).contains(BookingRecords.CUSTOMER_REASON)
			.noneMatch(reason -> reason != null && reason.contains("Fake reason"));
		assertThat(historyReasons(request.id())).contains(BookingRecords.CUSTOMER_REASON)
			.noneMatch(reason -> reason != null && reason.contains("Fake reason"));
		assertThat(this.jdbc.sql("SELECT withdrawal_reason FROM service_requests WHERE id = :id")
			.param("id", request.id())
			.query(String.class)
			.single()).isEqualTo(withdrawal);
		assertThat(inEthiopia(() -> this.offers.getOwn(this.fixtures.customerId, offer.id())).version(1)
			.orElseThrow()
			.rejectionReason()).isEqualTo(rejection);
	}

	@Test
	void aProvisionalAllocationIsNotSupportedYet() {
		RequestView request = this.fixtures.requestUnderReview();
		OfferDraft held = new OfferDraft("regular", AgreementKind.ONE_TIME_ORDER, this.fixtures.visit(), null,
				Set.of(), new ProviderArrangement(ProviderArrangementKind.PROVISIONALLY_ALLOCATED, UuidV7.next()),
				null);

		assertThatThrownBy(() -> inEthiopia(() -> this.offers.create(this.fixtures.staff, request.id(), held)))
			.isInstanceOfSatisfying(InvalidBookingInputException.class, ex -> assertThat(ex.errors())
				.contains(new InputError("/providerArrangement/kind", OfferTerms.ARRANGEMENT_NOT_SUPPORTED)));
	}

	@Test
	void theAgreementKeepsTheJobDetailsOfTheAcceptedOffer() {
		RequestView request = inEthiopia(() -> {
			RequestDetails details = this.fixtures.details();
			RequestView draft = this.requests.create(this.fixtures.customerId, this.fixtures.serviceCode,
					new RequestDetails(details.variantCode(), details.model(), details.form(), details.serviceAddress(),
							details.preferredSchedule(), null, "Fake note: ring twice"));
			RequestView submitted = this.requests.submit(this.fixtures.customerId, draft.id(), draft.lockVersion());
			return this.requests.startReview(this.fixtures.staff, submitted.id(), submitted.lockVersion());
		});
		OfferView offer = inEthiopia(() -> {
			OfferView drafted = this.offers.create(this.fixtures.staff, request.id(), this.fixtures.draft());
			return this.offers.send(this.fixtures.staff, drafted.id(), drafted.lockVersion(), 1);
		});

		UUID agreementId = accept(offer, 1).agreement().id();

		AgreedServiceView service = inEthiopia(() -> this.agreements.agreedService(agreementId)).orElseThrow();
		assertThat(service.serviceCode()).isEqualTo(this.fixtures.serviceCode);
		assertThat(service.variantCode()).isEqualTo("regular");
		JobCardView card = inEthiopia(() -> this.agreements.jobCard(agreementId)).orElseThrow();
		assertThat(card.customerNotes()).isEqualTo("Fake note: ring twice");
		// Booking holds no separate first name, and never derives one (P1.SL2 Q3).
		assertThat(card.recipientFirstName()).isNull();
	}

	@Test
	void anOfferForAVariantNoLongerOfferedIsNotAccepted() {
		OfferView offer = this.fixtures.sentOffer();
		// The catalogue has no published operation to deactivate a variant yet: as an administrator would.
		this.jdbc.sql("""
				UPDATE service_variants SET active = false
				WHERE code = 'regular' AND service_id = (SELECT id FROM services WHERE code = :service)
				""").param("service", this.fixtures.serviceCode).update();

		assertThatThrownBy(() -> accept(offer, 1)).isInstanceOfSatisfying(BookingStateConflictException.class,
				ex -> assertThat(ex.reason()).isEqualTo(AgreementCreation.SERVICE_NOT_OFFERED + " VARIANT_NOT_ACTIVE"));
		assertThat(this.fixtures.agreementsOf(offer.id())).isZero();
		assertThat(this.fixtures.invoicesOf(offer.id())).isZero();
		assertThat(request(offer).status()).isEqualTo(RequestStatus.OFFERED);
	}

	@Test
	void customerNotesWithANulCharacterAreRefused() {
		RequestDetails details = this.fixtures.details();
		RequestDetails withNul = new RequestDetails(details.variantCode(), details.model(), details.form(),
				details.serviceAddress(), details.preferredSchedule(), null, "Fake note\u0000");

		assertThatThrownBy(() -> inEthiopia(
				() -> this.requests.create(this.fixtures.customerId, this.fixtures.serviceCode, withNul)))
			.isInstanceOfSatisfying(InvalidBookingInputException.class,
					ex -> assertThat(ex.errors()).containsExactly(new InputError("/customerNotes", "invalid")));
		RequestView draft = inEthiopia(() -> this.requests.create(this.fixtures.customerId, this.fixtures.serviceCode,
				RequestDetails.NONE));
		RequestChanges notes = new RequestChanges(draft.lockVersion(), null, null, null, null, null, null,
				new RequestChanges.Replacement<>("Fake\u0000note"));
		assertThatThrownBy(() -> inEthiopia(() -> this.requests.update(this.fixtures.customerId, draft.id(), notes)))
			.isInstanceOf(InvalidBookingInputException.class);
	}

	private OfferView sendWithVisit(LocalDate date, LocalTime start) {
		RequestView request = this.fixtures.requestUnderReview();
		OfferDraft draft = new OfferDraft("regular", AgreementKind.ONE_TIME_ORDER,
				new ScheduleRule.OneTime(date, start, Duration.ofHours(4)), null, Set.of(),
				ProviderArrangement.TO_BE_ASSIGNED, null);
		return inEthiopia(() -> {
			OfferView drafted = this.offers.create(this.fixtures.staff, request.id(), draft);
			return this.offers.send(this.fixtures.staff, drafted.id(), drafted.lockVersion(), 1);
		});
	}

	/** Publishes an illustrative overtime policy for the test service's regular variant. */
	private void publishOvertimePolicy(String step) {
		ConfigType type = this.configTypes.stream()
			.filter(candidate -> candidate.name().equals(PolicyKind.OVERTIME.typeName()))
			.findFirst()
			.orElseThrow();
		String key = AgreementCreation.policyKey(this.fixtures.serviceCode, "regular");
		inEthiopia(() -> {
			ConfigVersion draft = this.configVersions.createDraft(type, key,
					ConfigContent.parse("{\"step\": \"" + step + "\", \"maximumPerOccurrence\": \"PT2H\"}"),
					"illustrative values", BookingFixtures.MAKER);
			this.configVersions.submitForApproval(type, draft.id(), null, BookingFixtures.MAKER);
			return this.configVersions.approve(type, draft.id(), BookingFixtures.CHECKER);
		});
	}

	private int snapshotsOfService() {
		return this.jdbc.sql("SELECT count(*) FROM price_snapshots WHERE service_code = :service")
			.param("service", this.fixtures.serviceCode)
			.query(Integer.class)
			.single();
	}

	private List<String> historyReasons(UUID recordId) {
		return this.jdbc.sql("SELECT reason FROM status_history WHERE record_id = :id ORDER BY record_seq")
			.param("id", recordId)
			.query((rows, number) -> rows.getString(1))
			.list();
	}

	/** Inserts a copy of a version under a new number, as a second writer bypassing the service. */
	private void copyVersion(UUID versionId) {
		this.jdbc.sql("""
				INSERT INTO offer_versions (id, number, market_id, offer_id, status, agreement_kind, service_code,
				    variant_code, schedule, time_zone, form_number, form_version_id, answers, conditions,
				    price_snapshot_id, pay_book_key, pay_book_number, pay_book_hash, inclusions, exclusions,
				    policies, provider_arrangement, provider_id, message_to_customer, created_by_staff_id, sent_at,
				    expires_at, decided_at, rejection_reason, withdrawal_note_id, withdrawal_message, accepted_at,
				    agreement_id, invoice_id, version, created_at, updated_at)
				SELECT :copy, number + 100, market_id, offer_id, status, agreement_kind, service_code, variant_code,
				    schedule, time_zone, form_number, form_version_id, answers, conditions, price_snapshot_id,
				    pay_book_key, pay_book_number, pay_book_hash, inclusions, exclusions, policies,
				    provider_arrangement, provider_id, message_to_customer, created_by_staff_id, sent_at, expires_at,
				    decided_at, rejection_reason, withdrawal_note_id, withdrawal_message, accepted_at, agreement_id,
				    invoice_id, version, created_at, updated_at
				FROM offer_versions WHERE id = :id
				""").param("copy", UuidV7.next()).param("id", versionId).update();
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
