package com.homeservice.api.administration.versioning;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Context;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Event;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory;

/**
 * The tests generated from {@link ConfigVersionLifecycle#TABLE}, run through the
 * {@link ConfigVersions} service against the database (P0.11's guide): for every case a real
 * version is brought into the row's from-state, with the facts of the case's context made true
 * (the type requires approval, the actor made the version, the version is the active one), the
 * event is applied through the service, and the result is read back from the status history and
 * the published events. This proves the service implements exactly the table.
 */
@IntegrationTest
class ConfigVersionLifecycleIntegrationTest {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	/** Makes versions when the case's actor is not their maker. */
	static final ConfigAction SET_UP = ConfigAction.by(Actor.staff("staff-set-up"), "test-set-up");

	/** Approves versions while setting up, never a maker. */
	static final ConfigAction SET_UP_CHECKER = ConfigAction.by(Actor.staff("staff-set-up-checker"), "test-set-up");

	@Autowired
	ConfigVersions versions;

	@Autowired
	ConfigVersionEventRecorder events;

	@Autowired
	Clock clock;

	@TestFactory
	Stream<DynamicNode> configVersionTransitionsThroughTheService() {
		return TransitionTableTestFactory.forTable(ConfigVersionLifecycle.TABLE, ConfigVersionLifecycleTests.FIXTURES)
			.executor(this::applyThroughTheService)
			.tests();
	}

	private TransitionResult<Status, Event> applyThroughTheService(Status from, Event event, Actor actor,
			Context context) {
		return inEthiopia(() -> {
			ConfigType type = context.approvalRequired() ? TestConfigTypes.APPROVED : TestConfigTypes.POLICY;
			// The only guarded row about makers (APPROVE) allows staff alone; for other actors the
			// case's "maker" fact is not set up, and the actor check rejects them before any guard.
			boolean actorMakes = context.actorIsMaker() && actor.type() == ActorType.STAFF;
			ConfigAction maker = actorMakes ? ConfigAction.by(actor, "test-set-up") : SET_UP;
			ConfigVersion version = inState(from, type, maker, context.currentlyActive());
			int publishedBefore = this.events.publishedFor(version.id()).size();
			int archivedBefore = this.events.archivedFor(version.id()).size();

			ConfigAction action = ConfigAction.by(actor, "test-suite").because("Generated test");
			ConfigVersion after = switch (event) {
				case PUBLISH -> this.versions.publish(type, version.id(), null, action);
				case SUBMIT_FOR_APPROVAL -> this.versions.submitForApproval(type, version.id(), null, action);
				case APPROVE -> this.versions.approve(type, version.id(), action);
				case REJECT -> this.versions.reject(type, version.id(), action);
				case ARCHIVE -> this.versions.archive(type, version.id(), action);
				case DISCARD -> this.versions.discard(type, version.id(), action);
			};

			List<StatusHistoryEntry> timeline = this.versions.timeline(type, after.id());
			StatusHistoryEntry last = timeline.get(timeline.size() - 1);
			// Only the events this transition published, not those of the set-up.
			List<SideEffect> sideEffects = new ArrayList<>();
			if (this.events.publishedFor(after.id()).size() > publishedBefore) {
				sideEffects.add(ConfigVersionLifecycle.VERSION_PUBLISHED);
			}
			if (this.events.archivedFor(after.id()).size() > archivedBefore) {
				sideEffects.add(ConfigVersionLifecycle.VERSION_ARCHIVED);
			}
			return new TransitionResult<>(ConfigVersionLifecycle.TABLE.name(),
					Status.valueOf(Objects.requireNonNull(last.previousStatus())), Event.valueOf(last.event()),
					Status.valueOf(last.newStatus()), last.actor(), sideEffects);
		});
	}

	/**
	 * A fresh version (its own key) in {@code status}. For {@code PUBLISHED}, it is the active
	 * version if {@code active}, otherwise a scheduled one.
	 */
	private ConfigVersion inState(Status status, ConfigType type, ConfigAction maker, boolean active) {
		String key = "test-" + UuidV7.next();
		ConfigVersion draft = this.versions.createDraft(type, key, content(), null, maker);
		return switch (status) {
			case DRAFT -> draft;
			case PENDING_APPROVAL -> this.versions.submitForApproval(type, draft.id(), null, maker);
			case DISCARDED -> this.versions.discard(type, draft.id(), maker);
			case REJECTED -> this.versions.reject(type,
					this.versions.submitForApproval(type, draft.id(), null, maker).id(), maker.because("Set-up"));
			case PUBLISHED -> published(type, draft, maker, active ? null : inThirtyDays());
			case ARCHIVED -> this.versions.archive(type, published(type, draft, maker, inThirtyDays()).id(),
					maker.because("Set-up"));
		};
	}

	private ConfigVersion published(ConfigType type, ConfigVersion draft, ConfigAction maker,
			@Nullable Instant effectiveFrom) {
		if (type.publishApproval() == ConfigType.PublishApproval.REQUIRED) {
			this.versions.submitForApproval(type, draft.id(), effectiveFrom, maker);
			return this.versions.approve(type, draft.id(), SET_UP_CHECKER);
		}
		return this.versions.publish(type, draft.id(), effectiveFrom, maker);
	}

	private Instant inThirtyDays() {
		return this.clock.instant().plus(Duration.ofDays(30));
	}

	private static ConfigContent content() {
		return ConfigContent.parse("{\"name\": \"Generated test\"}");
	}

	private static <T> T inEthiopia(Supplier<T> operation) {
		return MarketScope.call(ETHIOPIA, operation);
	}

}
