package com.homeservice.api.training;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The market's quiz settings (training.yaml {@code getAdminTrainingSettings}), seeded by
 * migration, every value ILLUSTRATIVE (Q2, Q3, Q4). Works in the caller's market scope; the caller
 * has checked the staff permission.
 */
@Service
public class TrainingSettingsService {

	private final TrainingRecords records;

	TrainingSettingsService(TrainingRecords records) {
		this.records = records;
	}

	/** @throws TrainingStateConflictException if the market has no training settings */
	@Transactional(readOnly = true)
	public TrainingSettingsView current() {
		return TrainingViews.settings(this.records.settings());
	}

}
