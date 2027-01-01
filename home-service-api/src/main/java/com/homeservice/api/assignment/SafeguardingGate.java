package com.homeservice.api.assignment;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.homeservice.api.assignment.SafeguardingClearanceSource.Verdict;
import com.homeservice.api.catalogue.CatalogueService;
import com.homeservice.api.catalogue.ServiceSummaryView;

/**
 * The safeguarding gate of enhanced-tier work (support.yaml, CLEARANCE; Plan P1.S1: "a provider
 * without the safeguarding module or a recorded meet-and-greet can't be assigned to a childcare
 * visit"): asks the {@link SafeguardingClearanceSource} and FAILS CLOSED. Without a bean, every
 * provider lacks the meet-and-greet (as before P1.S1); for a provider it leaves out, the
 * requirements are not met. When the source throws outside a transaction, nobody is cleared; inside
 * one (an assignment step, a reaction) the exception is thrown on, because the source's own
 * transactional calls have marked that transaction rollback-only, or a failed statement has aborted
 * it: the step fails with an error, and nothing is written.
 * <p>
 * Used by the candidate search and every assignment step ({@link CandidateSearch}), by the release
 * of job details ({@link JobDetailsRelease}), and by the staffing view, which flags ACCEPTED work
 * whose provider is no longer cleared (support.yaml Q9: nothing is cancelled automatically).
 */
@Component
class SafeguardingGate {

	private static final Logger log = LoggerFactory.getLogger(SafeguardingGate.class);

	private final ObjectProvider<SafeguardingClearanceSource> sources;

	private final MarketSettings markets;

	private final CatalogueService catalogue;

	SafeguardingGate(ObjectProvider<SafeguardingClearanceSource> sources, MarketSettings markets,
			CatalogueService catalogue) {
		this.sources = sources;
		this.markets = markets;
		this.catalogue = catalogue;
	}

	/**
	 * The catalogue's current risk tier of the service, or empty when it is no longer active. It reads
	 * the active services without a lookup that throws, so a caller's transaction is never marked
	 * rollback-only.
	 */
	Optional<String> currentTier(String serviceCode) {
		return this.catalogue.findActiveServices(null, null)
			.stream()
			.filter(service -> service.code().equals(serviceCode))
			.map(ServiceSummaryView::riskTierCode)
			.findFirst();
	}

	/**
	 * Whether a visit of the service needs the safeguarding clearance: its recorded tier or the
	 * catalogue's current one is not exempt ({@code meet-and-greet-exempt-risk-tier-codes}). A service
	 * that is no longer active counts as needing it (fail closed).
	 */
	boolean applies(String serviceCode, String recordedRiskTierCode) {
		return applies(serviceCode, recordedRiskTierCode, currentTiers());
	}

	/** As {@link #applies(String, String)}, with the current tiers read once ({@link #currentTiers}). */
	boolean applies(String serviceCode, String recordedRiskTierCode, Map<String, String> currentTiers) {
		String current = currentTiers.get(serviceCode);
		return (current == null) || this.markets.needsMeetAndGreet(recordedRiskTierCode, current);
	}

	/** The current risk tier of each active service, by service code, read once for many checks. */
	Map<String, String> currentTiers() {
		Map<String, String> tiers = new HashMap<>();
		this.catalogue.findActiveServices(null, null).forEach(service -> tiers.put(service.code(), service.riskTierCode()));
		return tiers;
	}

	/** Each provider's verdict, fail-closed. */
	Map<UUID, Verdict> verdicts(String serviceCode, String recordedRiskTierCode, @Nullable UUID customerId,
			boolean forPlacement, Collection<UUID> providerIds) {
		Map<UUID, Verdict> verdicts = new HashMap<>();
		if (providerIds.isEmpty()) {
			return verdicts;
		}
		SafeguardingClearanceSource source = this.sources.getIfUnique();
		if (source == null) {
			providerIds.forEach(id -> verdicts.put(id, Verdict.MEET_AND_GREET_NOT_RECORDED));
			return verdicts;
		}
		Map<UUID, Verdict> answered;
		try {
			answered = source.verdicts(serviceCode, recordedRiskTierCode, customerId, forPlacement, providerIds);
		}
		catch (RuntimeException ex) {
			if (TransactionSynchronizationManager.isActualTransactionActive()) {
				throw ex;
			}
			log.warn("Treating {} providers as not cleared: the safeguarding clearance could not be checked ({})",
					providerIds.size(), ex.getClass().getName());
			answered = Map.of();
		}
		for (UUID id : providerIds) {
			Verdict verdict = answered.get(id);
			verdicts.put(id, (verdict != null) ? verdict : Verdict.REQUIREMENT_NOT_MET);
		}
		return verdicts;
	}

	/**
	 * Each provider's verdict for taking on NEW work (the candidate search and every assignment step):
	 * as {@link #verdicts}, and REQUIREMENT_NOT_MET for a provider the source holds back from new
	 * enhanced-tier work (support.yaml Q8: a concern waiting for the safeguarding officer). Fail-closed
	 * as {@link #verdicts}: when the source throws outside a transaction, everyone is held back; inside
	 * one, the exception is thrown on.
	 */
	Map<UUID, Verdict> verdictsForNewWork(String serviceCode, String recordedRiskTierCode, @Nullable UUID customerId,
			boolean forPlacement, Collection<UUID> providerIds) {
		Map<UUID, Verdict> verdicts = verdicts(serviceCode, recordedRiskTierCode, customerId, forPlacement, providerIds);
		SafeguardingClearanceSource source = this.sources.getIfUnique();
		if (source == null || providerIds.isEmpty()) {
			return verdicts;
		}
		java.util.Set<UUID> held;
		try {
			held = source.heldFromNewWork(providerIds);
		}
		catch (RuntimeException ex) {
			if (TransactionSynchronizationManager.isActualTransactionActive()) {
				throw ex;
			}
			log.warn("Holding {} providers back from new work: the safeguarding hold could not be checked ({})",
					providerIds.size(), ex.getClass().getName());
			held = java.util.Set.copyOf(providerIds);
		}
		for (UUID id : held) {
			if (verdicts.containsKey(id)) {
				verdicts.merge(id, Verdict.REQUIREMENT_NOT_MET,
						(current, hold) -> (current == Verdict.CLEARED) ? hold : current);
			}
		}
		return verdicts;
	}

	/** Whether one provider is cleared, fail-closed. */
	boolean cleared(String serviceCode, String recordedRiskTierCode, @Nullable UUID customerId, boolean forPlacement,
			UUID providerId) {
		return verdicts(serviceCode, recordedRiskTierCode, customerId, forPlacement, java.util.List.of(providerId))
			.get(providerId) == Verdict.CLEARED;
	}

	/** The blocker of a verdict, or null when cleared. */
	static @Nullable CandidateBlockerCode blocker(Verdict verdict) {
		return switch (verdict) {
			case CLEARED -> null;
			case MEET_AND_GREET_NOT_RECORDED -> CandidateBlockerCode.MEET_AND_GREET_NOT_RECORDED;
			case REQUIREMENT_NOT_MET -> CandidateBlockerCode.SAFEGUARDING_REQUIREMENT_NOT_MET;
		};
	}

}
