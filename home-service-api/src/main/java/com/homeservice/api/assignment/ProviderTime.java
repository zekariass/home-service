package com.homeservice.api.assignment;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;

import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.assignment.persistence.TimeBlockQueries;
import com.homeservice.api.assignment.persistence.TimeBlockQueries.BlockRow;
import com.homeservice.api.assignment.persistence.TimeBlockQueries.NewBlock;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionResult;

/**
 * Writes provider time (assignment.yaml CONCURRENCY, HOLDS) inside the caller's transaction, in the
 * lock order: the provider's work lock first (step 3), then the provider's blocks (step 4), then the
 * status history (step 6). Every path that inserts, ends or lazily expires a block of a provider goes
 * through {@link #lock}, so the overlap check before an insert and the work-limit counts are
 * serialised per provider; the exclusion constraint is the backstop for any path that would not.
 */
@Component
class ProviderTime {

	static final String HOLD_KIND = TimeBlockKind.HOLD.name();

	/** The actor of every hold change: the module itself (STATUS DOMAINS "Hold"). */
	static final Actor SYSTEM = Actor.system("assignment");

	private final TimeBlockQueries blocks;

	private final StatusHistory history;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	ProviderTime(TimeBlockQueries blocks, StatusHistory history, ApplicationEventPublisher events, Clock clock) {
		this.blocks = blocks;
		this.history = history;
		this.events = events;
		this.clock = clock;
	}

	Instant now() {
		return this.clock.instant();
	}

	/**
	 * Takes the provider's work lock and lazily expires their ACTIVE holds whose {@code expiresAt}
	 * has passed (STATUS DOMAINS "Hold"), so a late timer never blocks anyone. Lazy expiry only
	 * deactivates those holds and their blocks: it cancels no timer and changes no assignment.
	 * Callers locking several providers use {@link #lockAll}.
	 */
	void lock(UUID providerId) {
		lockAll(List.of(providerId));
	}

	/**
	 * Takes the work locks of these providers in ascending ID order, every lock before any lazy
	 * expiry (the CONCURRENCY order: provider locks, then blocks, then history), then lazily
	 * expires each one's stale holds as {@link #lock} does.
	 */
	void lockAll(Collection<UUID> providerIds) {
		Instant now = now();
		List<UUID> ordered = new TreeSet<>(providerIds).stream().toList();
		ordered.forEach(providerId -> this.blocks.lockProvider(providerId, now));
		for (UUID providerId : ordered) {
			for (BlockRow stale : this.blocks.findStaleHolds(providerId, now)) {
				end(stale, HoldEvent.EXPIRE, null, "lazy-expiry");
			}
		}
	}

	/**
	 * Places a hold (ACTIVE), after {@link #lock} of its provider: refused if an active block of the
	 * provider overlaps its time plus the travel buffer.
	 * @throws ProviderHoldConflictException if the provider's time is taken; when the exclusion
	 * constraint is what refuses it, the transaction is failed and rolls back
	 */
	BlockRow placeHold(NewBlock hold, String source) {
		Objects.requireNonNull(hold.expiresAt(), "expiresAt");
		if (this.blocks.findOverlap(hold.providerId(), hold.startsAt(), hold.blockedUntil()).isPresent()) {
			throw new ProviderHoldConflictException(hold.providerId(), null);
		}
		BlockRow placed;
		try {
			placed = this.blocks.insert(hold, now());
		}
		catch (TimeBlockQueries.OverlapException ex) {
			throw new ProviderHoldConflictException(hold.providerId(), ex);
		}
		this.history.recordTransition(StatusChange.created(HoldLifecycle.RECORD_TYPE, placed.id(),
				MarketScope.require(), ProviderHoldStatus.ACTIVE, "PLACE", SYSTEM, source, null,
				now()));
		return placed;
	}

	/**
	 * Ends an ACTIVE hold through its transition table, with its history and a
	 * {@link ProviderHoldEnded} event. The caller holds the provider's lock.
	 * @throws com.homeservice.api.shared.statemachine.TransitionRejectedException if the table
	 * refuses it (for example EXPIRE before {@code expiresAt})
	 */
	/**
	 * Commits a provider's time to an ACCEPTED assignment (a COMMITMENT block, which has no status
	 * of its own), under the provider's lock.
	 * @throws ProviderHoldConflictException if another active block overlaps it
	 */
	BlockRow commit(UUID providerId, UUID assignmentId, Instant startsAt, Instant endsAt, int bufferMinutes) {
		NewBlock commitment = new NewBlock(providerId, TimeBlockKind.COMMITMENT.name(),
				ProviderHoldOwnerType.ASSIGNMENT.name(), assignmentId, null, startsAt, endsAt, bufferMinutes, null, null);
		if (this.blocks.findOverlap(providerId, startsAt, commitment.blockedUntil()).isPresent()) {
			throw new ProviderHoldConflictException(providerId, null);
		}
		try {
			return this.blocks.insert(commitment, now());
		}
		catch (TimeBlockQueries.OverlapException ex) {
			throw new ProviderHoldConflictException(providerId, ex);
		}
	}

	TransitionResult<ProviderHoldStatus, HoldEvent> end(BlockRow hold, HoldEvent event, @Nullable String reason,
			String source) {
		return end(hold, event, SYSTEM, reason, source);
	}

	/** {@link #end(BlockRow, HoldEvent, String, String)} by this actor (the table allows SYSTEM only). */
	TransitionResult<ProviderHoldStatus, HoldEvent> end(BlockRow hold, HoldEvent event, Actor actor,
			@Nullable String reason, String source) {
		Instant now = now();
		ProviderHoldStatus current = ProviderHoldStatus.valueOf(Objects.requireNonNull(hold.holdStatus(), "a hold"));
		TransitionResult<ProviderHoldStatus, HoldEvent> result = HoldLifecycle.TABLE.apply(current, event, actor,
				new HoldLifecycle.Context(now, Objects.requireNonNull(hold.expiresAt(), "a hold")));
		if (!this.blocks.endHold(hold.id(), hold.version(), result.to().name(), reason, now)) {
			throw new OptimisticLockingFailureException("Hold " + hold.id() + " changed meanwhile");
		}
		UUID marketId = MarketScope.require();
		this.history.recordTransition(HoldLifecycle.RECORD_TYPE, hold.id(), marketId, result, source, reason, now);
		this.events.publishEvent(new ProviderHoldEnded(UuidV7.next(), marketId, hold.id(),
				ProviderHoldOwnerType.valueOf(hold.ownerType()), hold.ownerId(), result.to()));
		return result;
	}

	static ProviderHoldView view(BlockRow hold) {
		return new ProviderHoldView(hold.id(), hold.providerId(), ProviderHoldOwnerType.valueOf(hold.ownerType()),
				hold.ownerId(), hold.offerVersion(),
				ProviderHoldStatus.valueOf(Objects.requireNonNull(hold.holdStatus(), "a hold")), hold.startsAt(),
				hold.endsAt(), hold.blockedUntil(), Objects.requireNonNull(hold.expiresAt(), "a hold"), hold.endedAt(),
				hold.endReason());
	}

}
