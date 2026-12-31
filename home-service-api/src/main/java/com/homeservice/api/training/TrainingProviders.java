package com.homeservice.api.training;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.homeservice.api.provider.ProviderCandidateView;
import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.provider.ProviderNotFoundException;
import com.homeservice.api.provider.ProviderSelfService;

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

	/** A provider's open record: its ID and the languages they speak, in their order. */
	record OpenRecord(UUID providerId, List<String> languages) {

		@Override
		public String toString() {
			return "OpenRecord[providerId=" + this.providerId + "]";
		}

	}

}
