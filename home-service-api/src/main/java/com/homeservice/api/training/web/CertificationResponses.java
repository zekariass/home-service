package com.homeservice.api.training.web;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.homeservice.api.training.CertificationAwardPage;
import com.homeservice.api.training.CertificationAwardStatus;
import com.homeservice.api.training.CertificationAwardView;
import com.homeservice.api.training.CertificationLevelView;
import com.homeservice.api.training.CertificationPathChangeStatus;
import com.homeservice.api.training.CertificationPathChangeView;
import com.homeservice.api.training.CertificationPathView;
import com.homeservice.api.training.MyCertificationView;
import com.homeservice.api.training.TrainingActorView;
import com.homeservice.api.training.TrainingModuleRefView;
import com.homeservice.api.training.TrainingModuleStatus;
import com.homeservice.api.training.TrainingText;

/** The certification response bodies of training.yaml, mapped from the services' views. */
final class CertificationResponses {

	private CertificationResponses() {
	}

	/** training.yaml TrainingActor. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record TrainingActorResponse(TrainingActorView.Type type, @Nullable UUID staffId) {

		static @Nullable TrainingActorResponse from(@Nullable TrainingActorView view) {
			return (view == null) ? null : new TrainingActorResponse(view.type(), view.staffId());
		}

	}

	/** provider.yaml CertificationLevel. */
	record CertificationLevelResponse(String code, List<TrainingText> names) {

		static CertificationLevelResponse from(CertificationLevelView view) {
			return new CertificationLevelResponse(view.code(), view.names());
		}

	}

	/** training.yaml TrainingModuleRef. */
	record TrainingModuleRefResponse(UUID moduleId, String code, List<TrainingText> names, TrainingModuleStatus status) {

		static TrainingModuleRefResponse from(TrainingModuleRefView view) {
			return new TrainingModuleRefResponse(view.moduleId(), view.code(), view.names(), view.status());
		}

	}

	/** training.yaml CertificationPathLevel. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CertificationPathLevelResponse(CertificationLevelResponse level,
			List<TrainingModuleRefResponse> requiredModules, @Nullable Integer validForMonths) {

		static CertificationPathLevelResponse from(CertificationPathView.Level view) {
			return new CertificationPathLevelResponse(CertificationLevelResponse.from(view.level()),
					view.requiredModules().stream().map(TrainingModuleRefResponse::from).toList(), view.validForMonths());
		}

	}

	/** training.yaml CertificationPath. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CertificationPathResponse(String skillCode, String categoryCode, List<TrainingText> skillNames,
			int pathVersion, long lockVersion, List<CertificationPathLevelResponse> levels, boolean illustrative,
			@Nullable Instant updatedAt, @Nullable TrainingActorResponse updatedBy) {

		static CertificationPathResponse from(CertificationPathView view) {
			return new CertificationPathResponse(view.skillCode(), view.categoryCode(), view.skillNames(),
					view.pathVersion(), view.lockVersion(),
					view.levels().stream().map(CertificationPathLevelResponse::from).toList(), view.illustrative(),
					view.updatedAt(), TrainingActorResponse.from(view.updatedBy()));
		}

	}

	/** training.yaml CertificationPathList. */
	record CertificationPathListResponse(List<CertificationPathResponse> items) {

		static CertificationPathListResponse from(List<CertificationPathView> views) {
			return new CertificationPathListResponse(views.stream().map(CertificationPathResponse::from).toList());
		}

	}

	/** training.yaml CertificationPathChange. The note and rejection reason are staff's, never logged. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CertificationPathChangeResponse(UUID id, String skillCode, CertificationPathChangeStatus status,
			int basedOnPathVersion, List<CertificationPathLevelResponse> levels, @Nullable String note,
			TrainingActorResponse proposedBy, Instant proposedAt, @Nullable TrainingActorResponse decidedBy,
			@Nullable Instant decidedAt, @Nullable String rejectionReason, @Nullable Integer appliedPathVersion) {

		static CertificationPathChangeResponse from(CertificationPathChangeView view) {
			return new CertificationPathChangeResponse(view.id(), view.skillCode(), view.status(),
					view.basedOnPathVersion(), view.levels().stream().map(CertificationPathLevelResponse::from).toList(),
					view.note(), Objects.requireNonNull(TrainingActorResponse.from(view.proposedBy())), view.proposedAt(),
					TrainingActorResponse.from(view.decidedBy()), view.decidedAt(), view.rejectionReason(),
					view.appliedPathVersion());
		}

		@Override
		public String toString() {
			return "CertificationPathChangeResponse[id=" + this.id + ", status=" + this.status + "]";
		}

	}

	/** training.yaml CertificationPathChangeList. */
	record CertificationPathChangeListResponse(List<CertificationPathChangeResponse> items) {

		static CertificationPathChangeListResponse from(List<CertificationPathChangeView> views) {
			return new CertificationPathChangeListResponse(
					views.stream().map(CertificationPathChangeResponse::from).toList());
		}

	}

	/** training.yaml CertificationAward. The end reason is staff's note, never logged. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CertificationAwardResponse(UUID id, UUID providerId, String skillCode, String levelCode,
			CertificationAwardStatus status, Instant awardedAt, int pathVersion, List<UUID> completionIds,
			boolean appliedToProviderRecord, @Nullable LocalDate expiresOn, @Nullable Instant endedAt,
			@Nullable TrainingActorResponse endedBy, @Nullable String endReason) {

		static CertificationAwardResponse from(CertificationAwardView view) {
			return new CertificationAwardResponse(view.id(), view.providerId(), view.skillCode(), view.levelCode(),
					view.status(), view.awardedAt(), view.pathVersion(), view.completionIds(),
					view.appliedToProviderRecord(), view.expiresOn(), view.endedAt(),
					TrainingActorResponse.from(view.endedBy()), view.endReason());
		}

		@Override
		public String toString() {
			return "CertificationAwardResponse[id=" + this.id + ", status=" + this.status + "]";
		}

	}

	/** training.yaml CertificationAwardPage. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CertificationAwardPageResponse(List<CertificationAwardResponse> items, @Nullable String nextCursor) {

		static CertificationAwardPageResponse from(CertificationAwardPage page) {
			return new CertificationAwardPageResponse(
					page.items().stream().map(CertificationAwardResponse::from).toList(), page.nextCursor());
		}

	}

	/** training.yaml MyCertificationAward. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MyCertificationAwardResponse(UUID awardId, CertificationLevelResponse level, CertificationAwardStatus status,
			Instant awardedAt, @Nullable LocalDate expiresOn) {

		static MyCertificationAwardResponse from(MyCertificationView.Award view) {
			return new MyCertificationAwardResponse(view.awardId(), CertificationLevelResponse.from(view.level()),
					view.status(), view.awardedAt(), view.expiresOn());
		}

	}

	/** training.yaml MyRequiredModule. */
	record MyRequiredModuleResponse(UUID moduleId, String code, List<TrainingText> names, boolean completed) {

		static MyRequiredModuleResponse from(MyCertificationView.RequiredModule view) {
			return new MyRequiredModuleResponse(view.moduleId(), view.code(), view.names(), view.completed());
		}

	}

	/** training.yaml MyNextLevel. */
	record MyNextLevelResponse(CertificationLevelResponse level, List<MyRequiredModuleResponse> requiredModules) {

		static @Nullable MyNextLevelResponse from(MyCertificationView.@Nullable NextLevel view) {
			return (view == null) ? null
					: new MyNextLevelResponse(CertificationLevelResponse.from(view.level()),
							view.requiredModules().stream().map(MyRequiredModuleResponse::from).toList());
		}

	}

	/** training.yaml MyCertification. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MyCertificationResponse(String skillCode, String categoryCode, List<TrainingText> skillNames,
			@Nullable CertificationLevelResponse currentLevel, List<MyCertificationAwardResponse> awards,
			@Nullable MyNextLevelResponse nextLevel) {

		static MyCertificationResponse from(MyCertificationView view) {
			CertificationLevelView current = view.currentLevel();
			return new MyCertificationResponse(view.skillCode(), view.categoryCode(), view.skillNames(),
					(current == null) ? null : CertificationLevelResponse.from(current),
					view.awards().stream().map(MyCertificationAwardResponse::from).toList(),
					MyNextLevelResponse.from(view.nextLevel()));
		}

	}

	/** training.yaml MyCertificationList. */
	record MyCertificationListResponse(List<MyCertificationResponse> items) {

		static MyCertificationListResponse from(List<MyCertificationView> views) {
			return new MyCertificationListResponse(views.stream().map(MyCertificationResponse::from).toList());
		}

	}

}
