package com.homeservice.api.communications;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.shared.access.StaffAccess;

/**
 * {@code provider.provider} records, checked through the provider module's published directory
 * (communications.yaml MODULE: provider does not implement the SPI, because communications calls
 * provider, and the reverse dependency would be a cycle). Staff need {@code provider.view-providers}.
 * A provider has no related records here.
 */
@Component
class ProviderTimelineSource implements TimelineSource {

	static final String PROVIDER = "provider.provider";

	static final String VIEW_PROVIDERS = "provider.view-providers";

	private final ProviderDirectory providers;

	private final StaffAccess access;

	ProviderTimelineSource(ProviderDirectory providers, StaffAccess access) {
		this.providers = providers;
		this.access = access;
	}

	@Override
	public boolean canView(RecordRef record, UUID staffUserId) {
		return record.recordType().equals(PROVIDER) && this.access.holds(VIEW_PROVIDERS)
				&& this.providers.find(record.recordId()).isPresent();
	}

	@Override
	public List<RecordRef> relatedRecords(RecordRef record, int limit) {
		return List.of();
	}

}
