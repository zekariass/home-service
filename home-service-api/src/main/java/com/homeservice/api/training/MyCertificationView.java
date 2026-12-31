package com.homeservice.api.training;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * One skill of the signed-in provider's career ladder (training.yaml MyCertification): the level
 * the provider record holds, training's awards for the skill, and what the next level needs.
 * What a level unlocks (pay, work) is not here (Q5).
 */
public record MyCertificationView(String skillCode, String categoryCode, List<TrainingText> skillNames,
		@Nullable CertificationLevelView currentLevel, List<Award> awards, @Nullable NextLevel nextLevel) {

	public MyCertificationView {
		skillNames = List.copyOf(skillNames);
		awards = List.copyOf(awards);
	}

	public record Award(UUID awardId, CertificationLevelView level, CertificationAwardStatus status, Instant awardedAt,
			@Nullable LocalDate expiresOn) {
	}

	/** The next level that has a path entry, and every module it needs, cumulatively (Q5). */
	public record NextLevel(CertificationLevelView level, List<RequiredModule> requiredModules) {

		public NextLevel {
			requiredModules = List.copyOf(requiredModules);
		}

	}

	public record RequiredModule(UUID moduleId, String code, List<TrainingText> names, boolean completed) {

		public RequiredModule {
			names = List.copyOf(names);
		}

	}

}
