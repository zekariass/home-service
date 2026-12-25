package com.homeservice.api.booking;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.booking.persistence.OfferEntity;
import com.homeservice.api.booking.persistence.OfferRepository;
import com.homeservice.api.booking.persistence.OfferVersionEntity;
import com.homeservice.api.booking.persistence.OfferVersionRepository;
import com.homeservice.api.booking.persistence.RequestEntity;
import com.homeservice.api.booking.persistence.RequestRepository;
import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.scheduling.agreement.ScheduleRule;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.Transition;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory;
import com.homeservice.api.shared.time.TestClock;

import tools.jackson.databind.node.JsonNodeFactory;

/**
 * The booking transition tables, tested row by row, guard by guard, actor by actor and for every
 * (state, event) pair without a row (AGENTS.md, state machines), through the module's transition
 * path with the rows' side effects ({@link BookingWorkflow#request}, {@link BookingWorkflow#version}):
 * the record stores the new status, the status history records it, and the side effects run (the
 * SLA, the expiry timer, the request's reaction to its offer). Each case runs in a transaction that
 * is rolled back, so it leaves nothing behind (the history is append-only).
 * <p>
 * Not through the public services ({@code RequestService}, {@code OfferService}): they reach a
 * state only by the whole flow (a priced, located request, a published service), and their own
 * checks (ownership, lock versions, the request's status) would refuse many generated cases
 * before the table is asked, so a test of a missing row would pass for the wrong reason. The one
 * exception to the side effects is a passing ACCEPT: creating the agreement and invoice needs that
 * whole flow, so it runs {@link BookingWorkflow#applyVersion} (the table, the status, the
 * history), and {@code BookingFlowIntegrationTest} proves its side effects.
 */
@IntegrationTest
class BookingTransitionTablesIntegrationTest {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	@Autowired
	BookingWorkflow workflow;

	@Autowired
	RequestRepository requests;

	@Autowired
	OfferRepository offers;

	@Autowired
	OfferVersionRepository versions;

	@Autowired
	StatusHistory history;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	TestClock clock;

	@AfterEach
	void releaseClock() {
		this.clock.useSystemTime();
	}

	static final TransitionTableTestFactory.Fixtures<RequestStatus, RequestEvent, RequestLifecycle.Context> REQUEST_FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public RequestLifecycle.Context passingContext(Transition<RequestStatus, RequestEvent, RequestLifecycle.Context> row) {
			return new RequestLifecycle.Context(row.event() == RequestEvent.SUBMIT_ON_BEHALF);
		}

		@Override
		public Optional<RequestLifecycle.Context> failingContext(
				Transition<RequestStatus, RequestEvent, RequestLifecycle.Context> row) {
			return Optional.of(new RequestLifecycle.Context(row.event() != RequestEvent.SUBMIT_ON_BEHALF));
		}

		@Override
		public RequestLifecycle.Context anyContext(RequestStatus state, RequestEvent event) {
			return RequestLifecycle.Context.NONE;
		}

	};

	static final TransitionTableTestFactory.Fixtures<OfferStatus, OfferEvent, OfferLifecycle.Context> OFFER_FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public OfferLifecycle.Context passingContext(Transition<OfferStatus, OfferEvent, OfferLifecycle.Context> row) {
			// EXPIRE needs its expiry reached; ACCEPT and REJECT need it ahead.
			return (row.event() == OfferEvent.EXPIRE) ? new OfferLifecycle.Context(NOW, NOW.minusSeconds(1))
					: new OfferLifecycle.Context(NOW, NOW.plus(Duration.ofHours(1)));
		}

		@Override
		public Optional<OfferLifecycle.Context> failingContext(
				Transition<OfferStatus, OfferEvent, OfferLifecycle.Context> row) {
			return Optional.of((row.event() == OfferEvent.EXPIRE)
					? new OfferLifecycle.Context(NOW, NOW.plus(Duration.ofHours(1)))
					: new OfferLifecycle.Context(NOW, NOW));
		}

		@Override
		public OfferLifecycle.Context anyContext(OfferStatus state, OfferEvent event) {
			return new OfferLifecycle.Context(NOW, NOW.plus(Duration.ofHours(1)));
		}

	};

	@TestFactory
	Stream<DynamicNode> requestTable() {
		return TransitionTableTestFactory.forTable(RequestLifecycle.TABLE, REQUEST_FIXTURES)
			.executor(this::applyRequest)
			.tests();
	}

	@TestFactory
	Stream<DynamicNode> offerVersionTable() {
		return TransitionTableTestFactory.forTable(OfferLifecycle.TABLE, OFFER_FIXTURES)
			.executor(this::applyVersion)
			.tests();
	}

	/** Creates a request in {@code from} (as staff started it, or the customer) and applies the event. */
	private TransitionResult<RequestStatus, RequestEvent> applyRequest(RequestStatus from, RequestEvent event,
			Actor actor, RequestLifecycle.Context context) {
		return MarketScope.call(ETHIOPIA, () -> this.transactions.execute(status -> {
			status.setRollbackOnly();
			RequestEntity request = request(from, context.startedByStaff());
			TransitionResult<RequestStatus, RequestEvent> result = this.workflow.request(request, event, actor,
					context, "test", null);
			if (request.getStatus() != result.to()) {
				throw new AssertionError("The request stored " + request.getStatus() + ", not " + result.to());
			}
			return result;
		}));
	}

	/** Creates a version in {@code from}, with the context's clock and expiry, and applies the event. */
	private TransitionResult<OfferStatus, OfferEvent> applyVersion(OfferStatus from, OfferEvent event, Actor actor,
			OfferLifecycle.Context context) {
		this.clock.fixAt(context.now());
		return MarketScope.call(ETHIOPIA, () -> this.transactions.execute(status -> {
			status.setRollbackOnly();
			RequestEntity request = request(RequestStatus.OFFERED, false);
			OfferEntity offer = this.offers.save(new OfferEntity(code("OF"), request.id(), UuidV7.next(), NOW));
			OfferVersionEntity version = this.versions
				.save(new OfferVersionEntity(offer.id(), 1, "test-service", UuidV7.next(), terms()));
			if (context.expiresAt() != null) {
				version.sent(context.now().minus(Duration.ofHours(2)), context.expiresAt());
			}
			version.moveTo(from);
			this.history.recordTransition(StatusChange.created(BookingRecords.OFFER_VERSION, version.id(), ETHIOPIA,
					from, "CREATE", actor, "test", null, NOW));
			TransitionResult<OfferStatus, OfferEvent> result = (event == OfferEvent.ACCEPT)
					? this.workflow.applyVersion(request, offer, version, event, actor, "test", null)
					: this.workflow.version(request, offer, version, event, actor, "test", null, stamped -> {
					});
			assertStored(version.getStatus(), result.to());
			return result;
		}));
	}

	private RequestEntity request(RequestStatus status, boolean startedByStaff) {
		RequestEntity request = this.requests.save(new RequestEntity(code("RQ"), UuidV7.next(),
				startedByStaff ? UuidV7.next() : null, startedByStaff ? RequestSource.PHONE : RequestSource.SELF_SERVICE,
				"test-service"));
		request.moveTo(status);
		this.history.recordTransition(StatusChange.created(BookingRecords.REQUEST, request.id(), ETHIOPIA, status,
				"CREATE", Actor.system("test"), "test", null, NOW));
		return request;
	}

	private static void assertStored(OfferStatus stored, OfferStatus expected) {
		if (stored != expected) {
			throw new AssertionError("The version stored " + stored + ", not " + expected);
		}
	}

	private static String code(String prefix) {
		String digits = UuidV7.next().toString().replace("-", "").toUpperCase();
		return prefix + "-" + digits.substring(24, 28) + "-" + digits.substring(28, 32);
	}

	private static OfferVersionEntity.Terms terms() {
		return new OfferVersionEntity.Terms(AgreementKind.ONE_TIME_ORDER, "standard",
				new ScheduleRule.OneTime(LocalDate.of(2033, 5, 12), LocalTime.of(9, 0), Duration.ofHours(4)),
				ZoneId.of("Africa/Addis_Ababa"), 1, UuidV7.next(), JsonNodeFactory.instance.objectNode(), Set.of(),
				UuidV7.next(), null, List.of(), List.of(), List.of(), ProviderArrangement.TO_BE_ASSIGNED, null);
	}

}
