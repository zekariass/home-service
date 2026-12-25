package com.homeservice.api.provider;

import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * The signed-in provider's own record (provider.yaml MyProviderProfile). {@code provider} holds
 * staff-only fields too (reasons, notes, who recorded what), which the provider app's responses
 * never map; it never holds the home coordinates.
 * @param application the stages the applicant needs, in order, with whether each is completed;
 * absent unless the record is APPLICANT
 */
public record OwnProfileView(ProviderView provider, @Nullable List<ApplicationStage> application) {

	public OwnProfileView {
		application = (application == null) ? null : List.copyOf(application);
	}

	/**
	 * A stage as the provider sees it: done or not.
	 * OPEN-QUESTION (P1.B0-C, Q17; https://github.com/zekariass/home-service/pull/44): how a provider
	 * learns that a stage failed is not settled. Placeholder, the contract's: a failed stage is shown
	 * as not completed, and staff tell the provider.
	 */
	public record ApplicationStage(PipelineStage stage, boolean completed) {
	}

}
