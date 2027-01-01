package com.homeservice.api.markets;

import static com.homeservice.api.shared.statemachine.ActorType.STAFF;
import static com.homeservice.api.shared.statemachine.ActorType.SYSTEM;

import com.homeservice.api.markets.persistence.GoLiveRequestEntity;
import com.homeservice.api.markets.persistence.PackEvidenceEntity;
import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The status domains of market set-up (markets.yaml MARKET STATUS, GO-LIVE, MARKET PACK, CITIES), one
 * transition table each. The services check each guard first, to answer with the contract's
 * problem; the tables hold the same guards, so no path can change a status without them.
 */
final class MarketSetupTables {

	static final String MARKET_RECORD = "markets.market";

	static final String GO_LIVE_RECORD = "markets.go-live-request";

	static final String EVIDENCE_RECORD = "markets.pack-evidence";

	static final String CITY_RECORD = "markets.city";

	static final String SUB_CITY_RECORD = "markets.sub-city";

	static final String ZONE_RECORD = "markets.coverage-zone";

	private MarketSetupTables() {
	}

	// --- markets.market ---

	enum MarketEvent {

		GO_LIVE

	}

	record MarketContext(boolean packComplete) {

	}

	static final Guard<MarketContext> MARKET_PACK_COMPLETE = Guard.of("market-pack-complete",
			MarketContext::packComplete);

	static final TransitionTable<MarketStatus, MarketEvent, MarketContext> MARKET = TransitionTable
		.builder(MARKET_RECORD, MarketStatus.class, MarketEvent.class, MarketContext.class)
		.transition(MarketStatus.DRAFT, MarketEvent.GO_LIVE, MarketStatus.LIVE)
		.allowedActors(SYSTEM)
		.guard(MARKET_PACK_COMPLETE)
		.add()
		.build();

	// --- markets.go-live-request ---

	enum GoLiveEvent {

		WITHDRAW, APPROVE, REJECT

	}

	/**
	 * What the go-live guards need: whether the caller is the owner account and not the requester,
	 * reviewed the fingerprint that was requested and is current, and whether the Market Pack,
	 * evaluated in this transaction, is complete. The contract's fresh-owner-authentication is not a
	 * guard here: {@code GoLiveService.decide} requires the recent second-factor sign-in (identity's
	 * step-up, 401) before the transaction starts, so no decision reaches the table without it.
	 */
	record GoLiveContext(boolean approverIsOwner, boolean approverIsNotRequester, boolean fingerprintCurrent,
			boolean packComplete) {

		static GoLiveContext forWithdrawal() {
			return new GoLiveContext(false, true, false, false);
		}

	}

	/**
	 * A row has one guard, so each combines the contract's guards: for an approval,
	 * approver-is-owner, approver-is-not-requester, reviewed-fingerprint-is-requested-and-current and
	 * market-pack-complete (fresh-owner-authentication is checked before, see {@link GoLiveContext}).
	 */
	static final Guard<GoLiveContext> OWNER_APPROVES_REQUESTED_COMPLETE_PACK = Guard.of(
			"owner-approves-requested-complete-pack",
			context -> context.approverIsOwner() && context.approverIsNotRequester() && context.fingerprintCurrent()
					&& context.packComplete());

	/** approver-is-owner and approver-is-not-requester, for a rejection. */
	static final Guard<GoLiveContext> OWNER_DECIDES_OTHERS_REQUEST = Guard.of("owner-decides-others-request",
			context -> context.approverIsOwner() && context.approverIsNotRequester());

	static final SideEffect MARKET_GOES_LIVE = SideEffect.named("market-goes-live");

	static final TransitionTable<GoLiveRequestEntity.Status, GoLiveEvent, GoLiveContext> GO_LIVE_REQUEST = TransitionTable
		.builder(GO_LIVE_RECORD, GoLiveRequestEntity.Status.class, GoLiveEvent.class, GoLiveContext.class)
		.transition(GoLiveRequestEntity.Status.PENDING, GoLiveEvent.WITHDRAW, GoLiveRequestEntity.Status.WITHDRAWN)
		.allowedActors(STAFF)
		.add()
		.transition(GoLiveRequestEntity.Status.PENDING, GoLiveEvent.APPROVE, GoLiveRequestEntity.Status.APPROVED)
		.allowedActors(STAFF)
		.guard(OWNER_APPROVES_REQUESTED_COMPLETE_PACK)
		.sideEffects(MARKET_GOES_LIVE)
		.add()
		.transition(GoLiveRequestEntity.Status.PENDING, GoLiveEvent.REJECT, GoLiveRequestEntity.Status.REJECTED)
		.allowedActors(STAFF)
		.guard(OWNER_DECIDES_OTHERS_REQUEST)
		.add()
		.build();

	// --- markets.pack-evidence ---

	enum EvidenceEvent {

		RECORD, MARK_NOT_APPLICABLE, WITHDRAW

	}

	record EvidenceContext(boolean notApplicableAllowed) {

	}

	static final Guard<EvidenceContext> NOT_APPLICABLE_ALLOWED = Guard.of("not-applicable-allowed",
			EvidenceContext::notApplicableAllowed);

	static final TransitionTable<PackEvidenceEntity.Status, EvidenceEvent, EvidenceContext> PACK_EVIDENCE;

	static {
		TransitionTable.Builder<PackEvidenceEntity.Status, EvidenceEvent, EvidenceContext> builder = TransitionTable
			.builder(EVIDENCE_RECORD, PackEvidenceEntity.Status.class, EvidenceEvent.class, EvidenceContext.class);
		for (PackEvidenceEntity.Status from : PackEvidenceEntity.Status.values()) {
			builder = builder.transition(from, EvidenceEvent.RECORD, PackEvidenceEntity.Status.RECORDED)
				.allowedActors(STAFF)
				.add()
				.transition(from, EvidenceEvent.MARK_NOT_APPLICABLE, PackEvidenceEntity.Status.NOT_APPLICABLE)
				.allowedActors(STAFF)
				.guard(NOT_APPLICABLE_ALLOWED)
				.add();
			if (from != PackEvidenceEntity.Status.MISSING) {
				builder = builder.transition(from, EvidenceEvent.WITHDRAW, PackEvidenceEntity.Status.MISSING)
					.allowedActors(STAFF)
					.add();
			}
		}
		PACK_EVIDENCE = builder.build();
	}

	// --- markets.city, markets.sub-city, markets.coverage-zone (markets.yaml, CITIES) ---

	/** A city, sub-city or coverage zone is active or not; it is never deleted. */
	enum GeographyStatus {

		ACTIVE, INACTIVE;

		static GeographyStatus of(boolean active) {
			return active ? ACTIVE : INACTIVE;
		}

	}

	enum GeographyEvent {

		ACTIVATE, DEACTIVATE

	}

	/** Activating and deactivating have no guard: staff with the set-up permissions decide. */
	record GeographyContext() {

	}

	static final TransitionTable<GeographyStatus, GeographyEvent, GeographyContext> CITY = activeOrNot(CITY_RECORD);

	static final TransitionTable<GeographyStatus, GeographyEvent, GeographyContext> SUB_CITY = activeOrNot(
			SUB_CITY_RECORD);

	static final TransitionTable<GeographyStatus, GeographyEvent, GeographyContext> ZONE = activeOrNot(ZONE_RECORD);

	private static TransitionTable<GeographyStatus, GeographyEvent, GeographyContext> activeOrNot(String recordType) {
		return TransitionTable
			.builder(recordType, GeographyStatus.class, GeographyEvent.class, GeographyContext.class)
			.transition(GeographyStatus.ACTIVE, GeographyEvent.DEACTIVATE, GeographyStatus.INACTIVE)
			.allowedActors(STAFF)
			.add()
			.transition(GeographyStatus.INACTIVE, GeographyEvent.ACTIVATE, GeographyStatus.ACTIVE)
			.allowedActors(STAFF)
			.add()
			.build();
	}

}
