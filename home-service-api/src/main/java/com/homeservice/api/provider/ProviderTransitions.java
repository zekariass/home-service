package com.homeservice.api.provider;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import com.homeservice.api.provider.StageOutcomeLifecycle.State;
import com.homeservice.api.provider.persistence.ProviderEntity;
import com.homeservice.api.provider.persistence.StageRecordEntity;
import com.homeservice.api.provider.persistence.StageRecordRepository;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionResult;

/**
 * Status changes of provider records and their stage outcomes: every one goes through
 * {@link ProviderLifecycle#TABLE} or {@link StageOutcomeLifecycle#TABLE} and the status history,
 * in the caller's transaction, and runs the side effects of the result. The services check the
 * guards first, to answer with the matching problem; the contexts they pass here say what they
 * found.
 */
@Component
class ProviderTransitions {

	private final ProviderRecords records;

	private final StageRecordRepository stages;

	private final DocumentTransitions documentTransitions;

	private final LeaveTransitions leaveTransitions;

	ProviderTransitions(ProviderRecords records, StageRecordRepository stages,
			DocumentTransitions documentTransitions, LeaveTransitions leaveTransitions) {
		this.records = records;
		this.stages = stages;
		this.documentTransitions = documentTransitions;
		this.leaveTransitions = leaveTransitions;
	}

	/**
	 * A status change applied, and the stored files its {@code END_RECORD} effect released: the
	 * caller deletes them from storage after the commit, never inside the transaction.
	 */
	record StatusApplied(TransitionResult<ProviderStatus, ProviderLifecycle.Event> result, List<UUID> filesToDelete) {
	}

	/** Changes the record's status, with its history entry, and runs the result's side effects. */
	StatusApplied changeStatus(ProviderEntity provider, ProviderLifecycle.Event event, Actor actor,
			ProviderLifecycle.Context context, String source, @Nullable String reason) {
		TransitionResult<ProviderStatus, ProviderLifecycle.Event> result = ProviderRecords
			.apply(ProviderLifecycle.TABLE, provider.getStatus(), event, actor, context);
		provider.changeStatus(result.to(), reason, this.records.now());
		this.records.recordTransition(ProviderLifecycle.RECORD_TYPE, provider.id(), result, source, reason);
		List<UUID> filesToDelete = new ArrayList<>();
		for (SideEffect effect : result.sideEffects()) {
			if (effect.equals(ProviderLifecycle.END_RECORD)) {
				filesToDelete.addAll(this.documentTransitions.endRecord(provider.id(),
						Objects.requireNonNullElse(reason, "Record ended")));
			}
			else if (effect.equals(ProviderLifecycle.CANCEL_OPEN_LEAVE)) {
				this.leaveTransitions.endRecord(provider);
			}
			else if (effect.equals(ProviderLifecycle.PASS_ACTIVATION_STAGE)) {
				systemPass(provider, PipelineStage.ACTIVATION);
			}
			else if (effect.equals(ProviderLifecycle.PUBLISH_STATUS_CHANGED)) {
				this.records.publishStatusChanged(provider.id(), result.from(), result.to());
			}
			else {
				throw new IllegalStateException("No handler for side effect " + effect);
			}
		}
		return new StatusApplied(result, List.copyOf(filesToDelete));
	}

	/**
	 * Records a stage outcome: a new stage record with its first history entry, or the record's
	 * latest outcome replaced with a history entry; then runs the result's side effects.
	 */
	TransitionResult<State, StageOutcomeLifecycle.Event> recordStage(ProviderEntity provider, PipelineStage stage,
			StageOutcome outcome, Actor actor, StageOutcomeLifecycle.Context context, @Nullable UUID documentId,
			@Nullable LocalDate validUntil, @Nullable String note, String source) {
		Optional<StageRecordEntity> existing = this.stages.findByProviderIdAndStage(provider.id(), stage);
		State from = existing.map(record -> State.of(record.getOutcome())).orElse(State.NOT_RECORDED);
		TransitionResult<State, StageOutcomeLifecycle.Event> result = ProviderRecords.apply(StageOutcomeLifecycle.TABLE,
				from, StageOutcomeLifecycle.Event.of(outcome), actor, context);
		ProviderActor recorder = ProviderActor.of(actor);
		if (existing.isPresent()) {
			StageRecordEntity record = existing.get();
			record.record(outcome, recorder, this.records.now(), documentId, validUntil, note);
			this.records.recordTransition(StageOutcomeLifecycle.RECORD_TYPE, record.id(), result, source, null);
		}
		else {
			StageRecordEntity record = this.stages.save(new StageRecordEntity(provider.id(), stage, outcome, recorder,
					this.records.now(), documentId, validUntil, note));
			this.records.recordCreated(StageOutcomeLifecycle.RECORD_TYPE, record.id(), result.to(),
					result.event().name().toLowerCase(Locale.ROOT), actor, source, null);
		}
		this.stages.flush();
		for (SideEffect effect : result.sideEffects()) {
			if (effect.equals(StageOutcomeLifecycle.PUBLISH_ELIGIBILITY_CHANGED)) {
				this.records.publishEligibilityChanged(provider);
			}
			else {
				throw new IllegalStateException("No handler for side effect " + effect);
			}
		}
		return result;
	}

	/** Records a stage the system passes (APPLICATION, ACTIVATION). */
	void systemPass(ProviderEntity provider, PipelineStage stage) {
		recordStage(provider, stage, StageOutcome.PASSED, Actor.system(ProviderRecords.SYSTEM_NAME),
				StageOutcomeLifecycle.Context.READY, null, null, null, ProviderRecords.SYSTEM_SOURCE);
	}

}
