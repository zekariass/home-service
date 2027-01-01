package com.homeservice.api.training;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.provider.ProviderStatus;

/**
 * A page of the practical sign-off queue (training.yaml TrainingSignOffQueuePage), oldest
 * {@code waitingSince} first. {@link Item#toString} leaves out the provider's name.
 */
public record TrainingSignOffQueueView(List<Item> items, @Nullable String nextCursor) {

	/** A provider waiting for a practical sign-off of a module. */
	public record Item(UUID providerId, String providerReference, String providerFullName,
			ProviderStatus providerStatus, TrainingModuleRefView module, Instant waitingSince) {

		@Override
		public String toString() {
			return "Item[providerId=" + this.providerId + ", moduleId=" + this.module.moduleId() + "]";
		}

	}

}
