package com.homeservice.api.scheduling.agreement;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.scheduling.persistence.AgreementEntity;
import com.homeservice.api.scheduling.persistence.ChangeRequestEntity;
import com.homeservice.api.scheduling.persistence.OccurrenceEntity;
import com.homeservice.api.scheduling.persistence.ScheduleEntity;

/** Maps the module's entities to its published views. */
final class SchedulingViews {

	private SchedulingViews() {
	}

	/** @param schedules every version of the agreement's schedule */
	static AgreementView agreement(AgreementEntity agreement, List<ScheduleEntity> schedules) {
		ScheduleEntity current = schedules.stream()
			.filter(schedule -> schedule.isEffective() && schedule.getEffectiveUntil() == null)
			.findFirst()
			.orElseGet(() -> schedules.stream().min(Comparator.comparingInt(ScheduleEntity::getNumber)).orElseThrow());
		return new AgreementView(agreement.id(), agreement.getReference(), agreement.getKind(), agreement.getStatus(),
				agreement.getOfferId(), agreement.getOfferVersion(), agreement.getPayerCustomerId(),
				agreement.getRecipientCustomerId(), agreement.getBusinessAccountId(), agreement.getPolicyKey(),
				agreement.getTimeZone(), agreement.getHolidayRule(), agreement.getAgreedPrice(), agreement.policies(),
				schedule(current), agreement.getGeneratedUntil(), agreement.getVersion());
	}

	static ScheduleView schedule(ScheduleEntity schedule) {
		return new ScheduleView(schedule.id(), schedule.getNumber(), schedule.rule(), schedule.getEffectiveFrom(),
				schedule.getEffectiveUntil());
	}

	static OccurrenceView occurrence(OccurrenceEntity occurrence, Instant now, Duration lockWindow) {
		return new OccurrenceView(occurrence.id(), occurrence.getAgreementId(), occurrence.getScheduleId(),
				occurrence.getStatus(), occurrence.getSlot(), occurrence.getStartsAt(), occurrence.getEndsAt(),
				occurrence.getTimeZone(), occurrence.isOnPublicHoliday(), occurrence.getExtension(),
				occurrence.getLocks(), occurrence.isLockedAt(now, lockWindow), occurrence.getReplacesOccurrenceId());
	}

	/** @param proposed the proposed schedule of a scope change, else {@code null} */
	static ChangeRequestView changeRequest(ChangeRequestEntity request, @Nullable ScheduleEntity proposed) {
		return new ChangeRequestView(request.id(), request.getAgreementId(), request.getOccurrenceId(),
				request.getKind(), request.getStatus(), request.getRequestedBy(),
				Objects.requireNonNull(request.getCreatedAt(), "createdAt"), request.getExpiresAt(),
				request.getNewStartsAt(), request.getNewEndsAt(), request.getExtension(), request.getPauseStartsOn(),
				request.getPauseEndsOn(), (proposed != null) ? schedule(proposed) : null, request.getNewAgreedPrice(),
				request.getPolicy(), request.getEvaluatedAt(), request.getChargeOutcome(), request.getCharge(),
				request.getProviderCompensated(), request.getReplacementOccurrenceId(), request.getDecidedAt(),
				request.getAppliedAt());
	}

}
