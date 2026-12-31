package com.homeservice.api.training;

import java.util.List;

/**
 * A certification level of a skill, with its names from the market's configuration (provider.yaml
 * CertificationLevel). Training never defines levels; it reads them from the provider module.
 */
public record CertificationLevelView(String code, List<TrainingText> names) {

	public CertificationLevelView {
		names = List.copyOf(names);
	}

}
