package com.homeservice.api.markets;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.homeservice.api.administration.versioning.ConfigVersionLifecycle;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Event;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.shared.statemachine.Transition;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The parts of {@link MarketSettingsService} that need no database. */
class MarketSettingsServiceTests {

	private static final Instant NOW = Instant.parse("2031-03-02T08:00:00Z");

	private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

	/** A version's lifecycle position: its status and whether it was submitted for approval. */
	private record Position(Status status, boolean submitted) {

	}

	/**
	 * The contract's lockVersion counts status changes: every transition of P0.20's lifecycle table
	 * adds exactly one, from every status a version can reach, so a stale lockVersion never matches
	 * and no two statuses on one version's path share a lockVersion.
	 */
	@Test
	void everyTransitionOfTheLifecycleAddsOneToTheLockVersion() {
		Set<Position> seen = new HashSet<>();
		Deque<Position> open = new ArrayDeque<>(List.of(new Position(Status.DRAFT, false)));
		int steps = 0;
		while (!open.isEmpty()) {
			Position from = open.pop();
			if (!seen.add(from)) {
				continue;
			}
			for (Transition<Status, Event, ConfigVersionLifecycle.Context> row : ConfigVersionLifecycle.TABLE
				.transitionsFrom(from.status())) {
				Position to = new Position(row.to(), from.submitted() || row.event() == Event.SUBMIT_FOR_APPROVAL);
				assertThat(MarketSettingsService.statusChanges(to.status(), to.submitted()))
					.as(from + " " + row.event() + " " + to)
					.isEqualTo(MarketSettingsService.statusChanges(from.status(), from.submitted()) + 1);
				open.push(to);
				steps++;
			}
		}
		assertThat(steps).isPositive();
		assertThat(EnumSet.copyOf(seen.stream().map(Position::status).toList())).isEqualTo(EnumSet.allOf(Status.class));
	}

	/** P0.20 refuses a time that passed after this module's check: answered 422 in_past, not 500. */
	@Test
	void aTimeThatPassedBeforeP020sCheckIsInPast() {
		Instant requested = NOW.minusMillis(1);
		assertThatThrownBy(() -> MarketSettingsService.notInThePast(() -> {
			throw new IllegalArgumentException("A config version cannot take effect in the past");
		}, requested, CLOCK)).isInstanceOfSatisfying(MarketSetupException.class, ex -> {
			assertThat(ex.getStatusCode().value()).isEqualTo(422);
			assertThat(ex.getBody().getProperties()).containsEntry("errors",
					List.of(Map.of("pointer", "/effectiveFrom", "code", "in_past")));
		});
	}

	@Test
	void anyOtherRefusalIsNotHidden() {
		IllegalArgumentException other = new IllegalArgumentException("Something else");
		assertThatThrownBy(() -> MarketSettingsService.notInThePast(() -> {
			throw other;
		}, NOW.plusSeconds(60), CLOCK)).isSameAs(other);
		assertThatThrownBy(() -> MarketSettingsService.notInThePast(() -> {
			throw other;
		}, null, CLOCK)).isSameAs(other);
	}

}
