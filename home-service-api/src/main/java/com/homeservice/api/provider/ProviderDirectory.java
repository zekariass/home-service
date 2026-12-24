package com.homeservice.api.provider;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.markets.GeoPoint;
import com.homeservice.api.provider.persistence.CategoryActivationRepository;
import com.homeservice.api.provider.persistence.ProviderEntity;
import com.homeservice.api.provider.persistence.ProviderRepository;

/**
 * Published reads for other modules' backend work, chiefly assignment's candidate search
 * (assignment.yaml, MODULE DEPENDENCIES): providers by ID or by active category, with their
 * languages, skills and coverage zones, and the home location for drawing the obfuscated search
 * point. Works in the caller's market scope. Nothing here is audited, so callers never pass what
 * it returns to a client: staff read the coordinates only through the audited
 * {@link ProviderService#homeLocation}.
 */
@Service
public class ProviderDirectory {

	private final ProviderRepository providers;

	private final CategoryActivationRepository activations;

	private final ProviderRecords records;

	ProviderDirectory(ProviderRepository providers, CategoryActivationRepository activations,
			ProviderRecords records) {
		this.providers = providers;
		this.activations = activations;
		this.records = records;
	}

	@Transactional(readOnly = true)
	public Optional<ProviderCandidateView> find(UUID providerId) {
		return this.providers.findById(providerId).map(provider -> this.records.candidates(List.of(provider)).get(0));
	}

	@Transactional(readOnly = true)
	public List<ProviderCandidateView> findByIds(List<UUID> providerIds) {
		return this.records.candidates(this.providers.findAllById(providerIds));
	}

	/**
	 * The ACTIVE providers activated for the category. Whether each is eligible for a given
	 * service is {@link ProviderEligibilityService#check(UUID, String)}.
	 */
	@Transactional(readOnly = true)
	public List<ProviderCandidateView> findActiveInCategory(String categoryCode) {
		List<UUID> ids = this.activations.findActiveProviderIds(categoryCode);
		List<ProviderEntity> active = this.providers.findAllById(ids)
			.stream()
			.filter(provider -> provider.getStatus() == ProviderStatus.ACTIVE)
			.toList();
		return this.records.candidates(active);
	}

	/**
	 * The exact home location, for backend use only (assignment draws the obfuscated search point
	 * from it, Q12). Personal data: never log it, return it to a client or compute a distance shown
	 * to anyone from it.
	 */
	@Transactional(readOnly = true)
	public Optional<GeoPoint> homeLocation(UUID providerId) {
		return this.providers.findById(providerId)
			.filter(ProviderEntity::hasHomeLocation)
			.map(provider -> new GeoPoint(ProviderRecords.required(provider.getHomeLatitude()).doubleValue(),
					ProviderRecords.required(provider.getHomeLongitude()).doubleValue()));
	}

}
