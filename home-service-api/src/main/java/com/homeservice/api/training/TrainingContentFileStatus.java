package com.homeservice.api.training;

/**
 * PENDING: the upload URL was issued, the content not checked yet. AVAILABLE: the content passed
 * the checks. REJECTED: it failed them and was deleted (training.yaml TrainingContentFileStatus).
 */
public enum TrainingContentFileStatus {

	PENDING, AVAILABLE, REJECTED

}
