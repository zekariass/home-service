package com.homeservice.api.catalogue;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.catalogue.forms.FormDefinition;

import tools.jackson.databind.JsonNode;

/**
 * One version of a service's form.
 *
 * @param serviceCode the service
 * @param formVersion the reference a record stores to read this version again
 * @param versionId the version's ID; a record may store it instead, with a composite foreign key
 * to {@code config_versions (id, market_id)}
 * @param status where the version is in its lifecycle
 * @param revision the draft revision, for editing a draft
 * @param schemaVersion the format version of the definition (1)
 * @param effectiveFrom from when it is in effect, once published
 * @param definition the definition as stored, both layers, for clients to render
 * @param form its logic layer, for validation
 */
public record ServiceFormView(String serviceCode, ConfigVersionRef formVersion, UUID versionId, Status status,
		long revision, int schemaVersion, @Nullable Instant effectiveFrom, JsonNode definition, FormDefinition form) {

	public ServiceFormView {
		Objects.requireNonNull(serviceCode, "serviceCode");
		Objects.requireNonNull(formVersion, "formVersion");
		Objects.requireNonNull(versionId, "versionId");
		Objects.requireNonNull(status, "status");
		definition = definition.deepCopy();
		Objects.requireNonNull(form, "form");
	}

	/** The version number. */
	public int number() {
		return formVersion.number();
	}

	@Override
	public JsonNode definition() {
		return definition.deepCopy();
	}

}
