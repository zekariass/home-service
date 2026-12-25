package com.homeservice.api.assignment;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.assignment.persistence.TimeBlockQueries;
import com.homeservice.api.assignment.persistence.TimeBlockQueries.BlockRow;
import com.homeservice.api.assignment.persistence.TimeBlockQueries.NewBlock;
import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.provider.ProviderNotFoundException;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * Holds on a provider's time for booking offer versions (Design §8.6: "when an offer names a
 * provider ... the backend places a time-limited hold on that provider's time. The hold expires with
 * the offer or checkout"; assignment.yaml HOLDS). Booking calls it in its own transaction, after
 * taking its own offer row, and so enters the lock order at step 3 (the provider locks): placing,
 * releasing and lazily expiring holds only, none of which cancels a timer.
 * <p>
 * A hold covers {@code [startsAt, endsAt + travelBuffer)} and is refused with
 * {@link ProviderHoldConflictException} (409 {@code provider-hold-conflict}) when another hold or
 * commitment of the provider overlaps it. It ends at {@code expiresAt} by its own timer
 * ({@code assignment.hold-expiry:<holdId>}), when booking releases it, or when it is converted
 * (P1.C1b: the agreement became ACTIVE). Assignment stores the offer ID and version as opaque IDs and
 * never calls booking.
 * <p>
 * OPEN-QUESTION (P1.C0-C, Q10; booking Q17): what a provisional allocation checks besides the time is
 * not settled. Placeholder: only that the provider's time is free (and the provider is a record of
 * the market); eligibility, flags and work limits are checked when the hold is converted.
 * <p>
 * Works in the caller's market scope and never enters one.
 */
@Service
public class ProviderHolds {

	/** The timer action that expires a hold at its {@code expiresAt}. */
	static final String EXPIRE_ACTION = "assignment.hold.expire";

	private final TimeBlockQueries blocks;

	private final ProviderTime time;

	private final ProviderDirectory providers;

	private final MarketSettings settings;

	private final Timers timers;

	ProviderHolds(TimeBlockQueries blocks, ProviderTime time, ProviderDirectory providers, MarketSettings settings,
			Timers timers) {
		this.blocks = blocks;
		this.time = time;
		this.providers = providers;
		this.settings = settings;
		this.timers = timers;
	}

	/**
	 * Places the hold of a booking offer version, for {@code providerId}'s time from {@code startsAt}
	 * to {@code endsAt}, until {@code expiresAt}. An ACTIVE hold of an earlier version of the same
	 * offer is released first ({@link HoldReleaseReason#OFFER_VERSION_SUPERSEDED}), in the same
	 * transaction, so a revised offer for the same time holds it again; both providers' locks are
	 * taken in ascending ID order. Idempotent per version: placing a version's hold again answers the
	 * hold it has, in whatever status it is now.
	 * @throws ProviderHoldConflictException if another hold or commitment of the provider overlaps
	 * @throws ProviderNotFoundException if the market has no such provider
	 * @throws IllegalArgumentException if the times are out of order, the hold would already have
	 * expired, or the version's hold was placed with other values
	 */
	@Transactional
	public ProviderHoldView placeForOffer(UUID offerId, int offerVersion, UUID providerId, Instant startsAt,
			Instant endsAt, Instant expiresAt) {
		Objects.requireNonNull(offerId, "offerId");
		if (offerVersion < 1 || !startsAt.isBefore(endsAt)) {
			throw new IllegalArgumentException("A hold needs a version from 1 and a start before its end");
		}
		Optional<ProviderHoldView> again = placedAlready(offerId, offerVersion, providerId, startsAt, endsAt, expiresAt);
		if (again.isPresent()) {
			return again.get();
		}
		if (!expiresAt.isAfter(this.time.now())) {
			throw new IllegalArgumentException("A hold expires in the future");
		}
		if (this.providers.find(providerId).isEmpty()) {
			throw new ProviderNotFoundException(providerId);
		}
		List<BlockRow> superseded = this.blocks.findByOwner(ProviderHoldOwnerType.OFFER_VERSION.name(), offerId)
			.stream()
			.filter(BlockRow::active)
			.toList();
		TreeSet<UUID> locked = new TreeSet<>(Comparator.naturalOrder());
		locked.add(providerId);
		superseded.forEach(hold -> locked.add(hold.providerId()));
		this.time.lockAll(locked);
		// Again under the locks: a concurrent placement of the same version may have placed it.
		again = placedAlready(offerId, offerVersion, providerId, startsAt, endsAt, expiresAt);
		if (again.isPresent()) {
			return again.get();
		}
		for (BlockRow hold : superseded) {
			// Re-read: the lock's lazy expiry may have ended it.
			BlockRow current = this.blocks.find(hold.id()).orElseThrow();
			if (current.active()) {
				this.time.end(current, HoldEvent.RELEASE, HoldReleaseReason.OFFER_VERSION_SUPERSEDED.name(), "booking");
			}
		}
		int buffer = this.settings.current().settings().travelBufferMinutes();
		BlockRow hold = this.time.placeHold(new NewBlock(providerId, ProviderTime.HOLD_KIND,
				ProviderHoldOwnerType.OFFER_VERSION.name(), offerId, offerVersion, startsAt, endsAt, buffer,
				ProviderHoldStatus.ACTIVE.name(), expiresAt), "booking");
		this.timers.schedule(TimerRequest.of(TimerTarget.of(HoldLifecycle.RECORD_TYPE, hold.id()), EXPIRE_ACTION, expiresAt)
			.withIdempotencyKey("assignment.hold-expiry:" + hold.id()));
		return ProviderTime.view(hold);
	}

	/** The version's hold if it was placed already, with the same values (else refused). */
	private Optional<ProviderHoldView> placedAlready(UUID offerId, int offerVersion, UUID providerId, Instant startsAt,
			Instant endsAt, Instant expiresAt) {
		Optional<BlockRow> placed = this.blocks.findOfferVersionHold(offerId, offerVersion);
		if (placed.isEmpty()) {
			return Optional.empty();
		}
		BlockRow hold = placed.get();
		if (!hold.providerId().equals(providerId) || !hold.startsAt().equals(startsAt) || !hold.endsAt().equals(endsAt)
				|| !Objects.equals(hold.expiresAt(), expiresAt)) {
			throw new IllegalArgumentException(
					"Offer " + offerId + " version " + offerVersion + " already has a hold with other values");
		}
		return Optional.of(ProviderTime.view(hold));
	}

	/**
	 * Releases the hold of a booking offer version (superseded, withdrawn or rejected). A hold that
	 * is no longer ACTIVE is left as it is. Its expiry timer is not cancelled: it finds the hold
	 * ended and does nothing.
	 * @return the hold as it is now, or empty if the version never had one
	 */
	@Transactional
	public Optional<ProviderHoldView> releaseForOffer(UUID offerId, int offerVersion, HoldReleaseReason reason) {
		Optional<BlockRow> found = this.blocks.findOfferVersionHold(offerId, offerVersion);
		if (found.isEmpty()) {
			return Optional.empty();
		}
		BlockRow hold = found.get();
		if (hold.active()) {
			this.time.lock(hold.providerId());
			BlockRow current = this.blocks.find(hold.id()).orElseThrow();
			if (current.active()) {
				this.time.end(current, HoldEvent.RELEASE, reason.name(), "booking");
			}
		}
		return this.blocks.find(hold.id()).map(ProviderTime::view);
	}

	/** Every hold placed for a booking offer, newest first. */
	@Transactional(readOnly = true)
	public List<ProviderHoldView> forOffer(UUID offerId) {
		return this.blocks.findByOwner(ProviderHoldOwnerType.OFFER_VERSION.name(), offerId)
			.stream()
			.map(ProviderTime::view)
			.toList();
	}

	/** A hold, if the market has one with this ID. */
	@Transactional(readOnly = true)
	public Optional<ProviderHoldView> find(UUID holdId) {
		return this.blocks.find(holdId).filter(block -> block.holdStatus() != null).map(ProviderTime::view);
	}

	/**
	 * The hold-expiry timer's work: expires the hold if it is still ACTIVE and its time has come.
	 * Under the provider's lock, whose lazy expiry ends it; a hold that was released, converted or
	 * already expired is left alone.
	 */
	@Transactional
	void expire(UUID holdId) {
		this.blocks.find(holdId).filter(BlockRow::active).ifPresent(hold -> this.time.lock(hold.providerId()));
	}

}
