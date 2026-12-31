package com.homeservice.api.training;

import java.util.List;
import java.util.UUID;

/** A module as other records name it (training.yaml TrainingModuleRef): its names in the current version. */
public record TrainingModuleRefView(UUID moduleId, String code, List<TrainingText> names, TrainingModuleStatus status) {

	public TrainingModuleRefView {
		names = List.copyOf(names);
	}

}
