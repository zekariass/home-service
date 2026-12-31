package com.homeservice.api.training;

/**
 * SINGLE_CHOICE: exactly one option is correct, and one may be chosen. MULTIPLE_CHOICE: one or
 * more options are correct, and the answer is correct only when exactly those are chosen
 * (training.yaml QuizQuestionType).
 */
public enum QuizQuestionType {

	SINGLE_CHOICE, MULTIPLE_CHOICE

}
