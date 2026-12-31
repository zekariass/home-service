package com.homeservice.api.training;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.homeservice.api.provider.CategoryActivationView;
import com.homeservice.api.provider.ProviderCandidateView;
import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.provider.ProviderNotFoundException;
import com.homeservice.api.provider.ProviderSelfService;
import com.homeservice.api.provider.ProviderView;

/**
 * The provider record a provider-app request acts on: the signed-in account's open record
 * (APPLICANT, ACTIVE or SUSPENDED), read through the provider module's published services
 * (training.yaml "Two audiences", Q11: a suspended provider may train). Without one every
 * operation answers 404.
 */
@Component
class TrainingProviders {

	private final ProviderSelfService self;

	private final ProviderDirectory directory;

	TrainingProviders(ProviderSelfService self, ProviderDirectory directory) {
		this.self = self;
		this.directory = directory;
	}

	/**
	 * The account's open record.
	 * @throws TrainingProviderNotFoundException if none is linked to the account, or its record is
	 * closed or offboarded
	 */
	OpenRecord openRecordOf(UUID accountId) {
		UUID providerId;
		try {
			providerId = this.self.recordOf(accountId);
		}
		catch (ProviderNotFoundException ex) {
			throw new TrainingProviderNotFoundException();
		}
		ProviderCandidateView provider = this.directory.find(providerId)
			.filter(candidate -> candidate.status().isOpen())
			.orElseThrow(TrainingProviderNotFoundException::new);
		return new OpenRecord(provider.id(), provider.languages());
	}

	/**
	 * The categories of the account's record (training.yaml {@code relevantSkillCodes},
	 * {@code listMyCertifications}): those the provider applied for, those they are activated for,
	 * and those of the skills they hold, in that order. Call after {@link #openRecordOf}.
	 */
	List<String> categoriesOf(UUID accountId) {
		ProviderView provider = this.self.profile(accountId).provider();
		Set<String> categories = new LinkedHashSet<>(provider.appliedCategoryCodes());
		provider.categoryActivations()
			.stream()
			.filter(CategoryActivationView::active)
			.forEach(activation -> categories.add(activation.categoryCode()));
		provider.skills().forEach(skill -> categories.add(skill.categoryCode()));
		return List.copyOf(categories);
	}

	/** A provider's open record: its ID and the languages they speak, in their order. */
	record OpenRecord(UUID providerId, List<String> languages) {

		@Override
		public String toString() {
			return "OpenRecord[providerId=" + this.providerId + "]";
		}

	}

}
