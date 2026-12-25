package com.homeservice.api.assignment;

/**
 * A component of a candidate's ranking score (Design §8.2: "a configurable weighted score:
 * distance, continuity or preferred status, rating, workload balance and certification level";
 * assignment.yaml RankingFactor, RANKING). Each is a value from 0 to 1.
 */
public enum RankingFactor {

	/** 1 - rounded distance from the search point / rounded radius: 0 at the radius. */
	DISTANCE,

	/** Has served this customer before, or is the customer's preferred provider. */
	CONTINUITY,

	/** The published rating average; neutral without one. */
	RATING,

	/** Fewer assigned minutes in the week is higher, so work is balanced. */
	WORKLOAD,

	/** The certification level for the slot's skill, among the skill's levels. */
	CERTIFICATION,

	/** Speaks a requested language; neutral when none is requested. */
	LANGUAGE

}
