package com.homeservice.api.training;

import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * What each level of one skill requires (training.yaml CertificationPath). {@code levels} lists
 * every configured level of the skill, lowest first; {@code pathVersion} 0 means the path was
 * never set, and is then illustrative (Q5).
 */
public record CertificationPathView(String skillCode, String categoryCode, List<TrainingText> skillNames,
		int pathVersion, long lockVersion, List<Level> levels, boolean illustrative, @Nullable Instant updatedAt,
		@Nullable TrainingActorView updatedBy) {

	public CertificationPathView {
		skillNames = List.copyOf(skillNames);
		levels = List.copyOf(levels);
	}

	/**
	 * A level and the modules it adds to the lower levels' (empty: never awarded by training).
	 * @param validForMonths how long its awards are valid; null for no expiry (Q6)
	 */
	public record Level(CertificationLevelView level, List<TrainingModuleRefView> requiredModules,
			@Nullable Integer validForMonths) {

		public Level {
			requiredModules = List.copyOf(requiredModules);
		}

	}

}
