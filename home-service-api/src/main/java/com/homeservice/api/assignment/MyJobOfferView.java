package com.homeservice.api.assignment;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.markets.CoverageZoneView;

/**
 * A job offer as the signed-in provider sees it (contract schema {@code MyJobOffer}; Design §7.2,
 * §7.5): what, when, roughly where, the role and the pay. Never the address, the map pin, the
 * customer, their notes, the price or anything about other providers (Q8).
 *
 * @param teamSize how many providers the job has slots for, this one included
 * @param area the coverage zone the service address falls in
 * @param approximateDistanceKm from the provider's search point, rounded up to whole kilometres
 * when the assignment was created; null when they had no home location then
 * @param responseWindowOpensAt when the response window opened or opens
 * @param respondBy the deadline to answer in the app (server time)
 * @param decidedAt when it stopped being OPEN, or null while it is
 */
public record MyJobOfferView(UUID assignmentId, MyJobOfferStatus status, AssignmentRole role, int teamSize,
		String serviceCode, String variantCode, Instant startsAt, Instant endsAt, ZoneId timeZone,
		CoverageZoneView area, @Nullable Integer approximateDistanceKm, AssignmentView.Pay pay, Instant offeredAt,
		Instant responseWindowOpensAt, Instant respondBy, @Nullable Instant decidedAt,
		Set<MyJobAction> allowedActions) {

	public MyJobOfferView {
		Objects.requireNonNull(assignmentId, "assignmentId");
		allowedActions = Set.copyOf(allowedActions);
	}

	/** The actions in the contract's order. */
	public List<MyJobAction> orderedActions() {
		return Arrays.stream(MyJobAction.values()).filter(this.allowedActions::contains).toList();
	}

}
