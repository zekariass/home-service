package com.homeservice.api.assignment;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import com.homeservice.api.assignment.SafeguardingClearanceSource.Verdict;

/**
 * The safeguarding gate of enhanced-tier work (support.yaml, CLEARANCE; Plan P1.S1: "a provider
 * without the safeguarding module or a recorded meet-and-greet can't be assigned to a childcare
 * visit"): asks the {@link SafeguardingClearanceSource} and FAILS CLOSED. Without a bean, every
 * provider lacks the meet-and-greet (as before P1.S1); when the source throws, and for a provider
 * it leaves out, the requirements are not met.
 * <p>
 * Used by the candidate search and every assignment step ({@link CandidateSearch}), by the release
 * of job details ({@link JobDetailsRelease}), and by the staffing view, which flags ACCEPTED work
 * whose provider is no longer cleared (support.yaml Q9: nothing is cancelled automatically).
 */
@Component
class SafeguardingGate {

	private static final Logger log = LoggerFactory.getLogger(SafeguardingGate.class);

	private final ObjectProvider<SafeguardingClearanceSource> sources;

	SafeguardingGate(ObjectProvider<SafeguardingClearanceSource> sources) {
		this.sources = sources;
	}

	/** Each provider's verdict, fail-closed. */
	Map<UUID, Verdict> verdicts(String serviceCode, String recordedRiskTierCode, @Nullable UUID customerId,
			Collection<UUID> providerIds) {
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
			answered = source.verdicts(serviceCode, recordedRiskTierCode, customerId, providerIds);
		}
		catch (RuntimeException ex) {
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

	/** Whether one provider is cleared, fail-closed. */
	boolean cleared(String serviceCode, String recordedRiskTierCode, @Nullable UUID customerId, UUID providerId) {
		return verdicts(serviceCode, recordedRiskTierCode, customerId, java.util.List.of(providerId))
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
