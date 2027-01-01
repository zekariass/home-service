package com.homeservice.api.communications;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.homeservice.api.identity.MarketPermissions;
import com.homeservice.api.identity.Permission;
import com.homeservice.api.provider.ProviderDirectory;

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

	private final MarketPermissions permissions;

	ProviderTimelineSource(ProviderDirectory providers, MarketPermissions permissions) {
		this.providers = providers;
		this.permissions = permissions;
	}

	@Override
	public boolean canView(RecordRef record, UUID staffUserId) {
		return record.recordType().equals(PROVIDER) && this.permissions.staffUserHas(staffUserId, Permission.of(VIEW_PROVIDERS))
				&& this.providers.find(record.recordId()).isPresent();
	}

	@Override
	public List<RecordRef> relatedRecords(RecordRef record, int limit) {
		return List.of();
	}

}
