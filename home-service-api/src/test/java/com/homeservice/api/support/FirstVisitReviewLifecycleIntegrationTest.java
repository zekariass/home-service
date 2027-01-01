package com.homeservice.api.support;

import static com.homeservice.api.support.SafeguardingTestData.ETHIOPIA;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Transition;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory;
import com.homeservice.api.support.FirstVisitReviewLifecycle.Context;
import com.homeservice.api.support.FirstVisitReviewLifecycle.Event;
import com.homeservice.api.support.persistence.FirstVisitReviewEntity;
import com.homeservice.api.support.persistence.FirstVisitReviewRepository;

/**
 * The first-visit review transition table (support.yaml, first-visit review status domain), tested
 * row by row, guard by guard, actor by actor and for every (state, event) pair without a row
 * (AGENTS.md, state machines), through the service's transition path
 * ({@link FirstVisitReviewService#apply} and {@link FirstVisitReviewService#record}): the review
 * stores the new status and the status history records it. Each case runs in a transaction that
 * is rolled back, so it leaves nothing behind. Fake IDs only.
 */
@IntegrationTest
class FirstVisitReviewLifecycleIntegrationTest {

	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	static final TransitionTableTestFactory.Fixtures<FirstVisitReviewStatus, Event, Context> FIXTURES = new TransitionTableTestFactory.Fixtures<>() {

		@Override
		public Context passingContext(Transition<FirstVisitReviewStatus, Event, Context> row) {
			return new Context(true);
		}

		@Override
		public Optional<Context> failingContext(Transition<FirstVisitReviewStatus, Event, Context> row) {
			return Optional.of(new Context(false));
		}

		@Override
		public Context anyContext(FirstVisitReviewStatus state, Event event) {
			return new Context(true);
		}

		@Override
		public Actor actor(ActorType type) {
			return new Actor(type, (type == ActorType.STAFF) ? UuidV7.next().toString() : "test-" + type.name());
		}

	};

	@Autowired
	FirstVisitReviewService service;

	@Autowired
	FirstVisitReviewRepository reviews;

	@Autowired
	StatusHistory history;

	@Autowired
	TransactionTemplate transactions;

	@TestFactory
	Stream<DynamicNode> firstVisitReviewTable() {
		return TransitionTableTestFactory.forTable(FirstVisitReviewLifecycle.TABLE, FIXTURES)
			.executor(this::apply)
			.tests();
	}

	/** Creates a review in {@code from}, with its history, and applies the event. */
	private TransitionResult<FirstVisitReviewStatus, Event> apply(FirstVisitReviewStatus from, Event event, Actor actor,
			Context context) {
		return MarketScope.call(ETHIOPIA, () -> this.transactions.execute(status -> {
			status.setRollbackOnly();
			Instant starts = NOW.plus(Duration.ofDays(1));
			Instant dueBy = starts.plus(Duration.ofHours(26));
			FirstVisitReviewEntity review = this.reviews.saveAndFlush(new FirstVisitReviewEntity(UuidV7.next(),
					UuidV7.next(), UuidV7.next(), UuidV7.next(), "test-care", "test-category", 1, starts,
					starts.plus(Duration.ofHours(2)), dueBy, dueBy.plus(Duration.ofHours(48)), from.name()));
			this.history.recordTransition(new StatusChange(FirstVisitReviewLifecycle.RECORD_TYPE, review.id(), ETHIOPIA,
					null, from.name(), FirstVisitReviewLifecycle.CREATED_EVENT, Actor.system("test"), "test", null,
					NOW));
			TransitionResult<FirstVisitReviewStatus, Event> result;
			try {
				result = FirstVisitReviewService.apply(review, event, actor, context);
			}
			catch (SafeguardingStateConflictException conflict) {
				if (conflict.getCause() instanceof TransitionRejectedException rejection) {
					throw rejection;
				}
				throw conflict;
			}
			this.service.record(review, result, null, "test", NOW);
			this.reviews.saveAndFlush(review);
			String stored = this.reviews.findById(review.id()).orElseThrow().getStatus();
			if (!result.to().name().equals(stored)) {
				throw new AssertionError("The review stored " + stored + ", not " + result.to());
			}
			return result;
		}));
	}

}
