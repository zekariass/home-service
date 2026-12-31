package com.homeservice.api.training;

/**
 * A provider's progress in a module (training.yaml TrainingProgressStatus). NOT_STARTED: no lesson
 * viewed, no attempt. IN_PROGRESS: started, the quiz not passed yet. AWAITING_SIGN_OFF: the quiz
 * passed (or the module has none), a practical sign-off is needed and none is COMPETENT yet.
 * COMPLETED: the provider has a COMPLETED completion of the module.
 */
public enum TrainingProgressStatus {

	NOT_STARTED, IN_PROGRESS, AWAITING_SIGN_OFF, COMPLETED

}
