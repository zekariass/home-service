package com.homeservice.api.provider;

import java.time.LocalDate;
import java.util.EnumSet;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import com.homeservice.api.provider.LeaveLifecycle.Event;
import com.homeservice.api.provider.persistence.LeaveRequestEntity;
import com.homeservice.api.provider.persistence.LeaveRequestRepository;
import com.homeservice.api.provider.persistence.ProviderEntity;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionResult;

/**
 * Leave request status changes shared by the leave service and the record's offboarding and
 * closure: every one goes through {@link LeaveLifecycle#TABLE} and the status history, in the
 * caller's transaction, and runs the side effects of the result.
 */
@Component
class LeaveTransitions {

	private final LeaveRequestRepository leave;

	private final ProviderRecords records;

	private final ProviderTimeZones zones;

	LeaveTransitions(LeaveRequestRepository leave, ProviderRecords records, ProviderTimeZones zones) {
		this.leave = leave;
		this.records = records;
		this.zones = zones;
	}

	/** Today in the provider's time zone, against which leave days are compared. */
	LocalDate today(ProviderEntity provider) {
		return LocalDate.ofInstant(this.records.now(), this.zones.of(provider.getHomeZoneId()));
	}

	static LeaveLifecycle.Context context(LeaveRequestEntity request, LocalDate today) {
		return new LeaveLifecycle.Context(!request.getStartsOn().isBefore(today), request.getStartsOn().isAfter(today),
				!request.getEndsOn().isBefore(today));
	}

	/**
	 * Applies the event, stores the new status with its history entry and who decided, and runs
	 * the result's side effects.
	 */
	TransitionResult<LeaveRequestStatus, Event> apply(LeaveRequestEntity request, Event event, Actor actor,
			LeaveLifecycle.Context context, @Nullable String decisionNote, @Nullable String messageToProvider) {
		TransitionResult<LeaveRequestStatus, Event> result = ProviderRecords.apply(LeaveLifecycle.TABLE,
				request.getStatus(), event, actor, context);
		request.changeStatus(result.to());
		request.decide(ProviderActor.of(actor), this.records.now(), decisionNote, messageToProvider);
		this.records.recordTransition(LeaveLifecycle.RECORD_TYPE, request.id(), result, ProviderRecords.sourceOf(actor),
				null);
		for (SideEffect effect : result.sideEffects()) {
			if (effect.equals(LeaveLifecycle.PUBLISH_AVAILABILITY_CHANGED)) {
				this.records.publish(new ProviderAvailabilityChanged(UuidV7.next(), MarketScope.require(),
						request.getProviderId()));
			}
			else if (effect.equals(LeaveLifecycle.PUBLISH_DECIDED)) {
				this.records.publish(new ProviderLeaveRequestDecided(UuidV7.next(), MarketScope.require(),
						request.getProviderId(), request.id(), result.to()));
			}
			else {
				throw new IllegalStateException("No handler for side effect " + effect);
			}
		}
		return result;
	}

	/**
	 * The record was offboarded or its application closed (provider.yaml, "Status domains"): its
	 * REQUESTED leave and its APPROVED leave that has not started are cancelled by the system.
	 * APPROVED leave that has started stays, as a record of what happened.
	 */
	void endRecord(ProviderEntity provider) {
		LocalDate today = today(provider);
		UUID providerId = provider.id();
		for (LeaveRequestEntity request : this.leave.findByProviderIdAndStatusIn(providerId,
				EnumSet.of(LeaveRequestStatus.REQUESTED, LeaveRequestStatus.APPROVED))) {
			LeaveLifecycle.Context context = context(request, today);
			if (request.getStatus() == LeaveRequestStatus.APPROVED && !context.notStarted()) {
				continue;
			}
			apply(request, Event.CANCEL, Actor.system(ProviderRecords.SYSTEM_NAME), context, null, null);
		}
		this.leave.flush();
	}

}
