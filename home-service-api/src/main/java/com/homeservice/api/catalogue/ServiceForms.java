package com.homeservice.api.catalogue;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.versioning.ConfigAction;
import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.administration.versioning.ConfigVersionNotFoundException;
import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.catalogue.forms.FormDefinition;
import com.homeservice.api.catalogue.forms.FormValidation;
import com.homeservice.api.catalogue.forms.FormValidator;
import com.homeservice.api.catalogue.persistence.ServiceRepository;
import com.homeservice.api.shared.market.MarketScope;

import tools.jackson.databind.JsonNode;

/**
 * Published API: the customer forms of services (Design §5.5, §5.6) as versioned configuration
 * (P0.20, type {@code catalogue.form}, key = the service code), and the server-side validation of
 * answers against exactly the version they were given to. Works in the caller's
 * {@link MarketScope}.
 * <p>
 * <b>Answers are stored with their form version.</b> A client renders the form in effect
 * ({@link #findFormInEffect}), validates the answers with {@code packages/forms}, and sends them
 * with the version number. {@link #answer} validates them again here, against that version, and
 * returns an {@link AnsweredForm} for the request to store. Later, {@link #reanswer} reads the
 * same version, so stored answers keep their meaning after the form changes.
 * <p>
 * Only published versions (in effect, scheduled or since archived) can be answered; a draft
 * cannot. Whether a request may still answer a version that has been superseded is the booking
 * module's decision.
 */
@Service
@Transactional(readOnly = true)
public class ServiceForms {

	private final ConfigVersions versions;

	private final ServiceRepository services;

	private final Clock clock;

	ServiceForms(ConfigVersions versions, ServiceRepository services, Clock clock) {
		this.versions = versions;
		this.services = services;
		this.clock = clock;
	}

	/** The published version of the service's form in effect now, if there is one. */
	public Optional<ServiceFormView> findFormInEffect(String serviceCode) {
		return findFormInEffectAt(serviceCode, clock.instant());
	}

	/** The published version of the service's form in effect at {@code at}, if there is one. */
	public Optional<ServiceFormView> findFormInEffectAt(String serviceCode, Instant at) {
		MarketScope.require();
		return versions.activeAt(CatalogueConfigTypes.FORM, serviceCode, at).map(ServiceForms::view);
	}

	/**
	 * One published version of the service's form, whatever has been published since.
	 * @throws ServiceFormNotFoundException if the service has no such version, or it was never
	 * published
	 */
	public ServiceFormView getPublishedForm(String serviceCode, int number) {
		MarketScope.require();
		ConfigVersion version;
		try {
			version = versions.get(CatalogueConfigTypes.FORM,
					new ConfigVersionRef(CatalogueConfigTypes.FORM.name(), serviceCode, number));
		}
		catch (ConfigVersionNotFoundException | IllegalArgumentException ex) {
			throw new ServiceFormNotFoundException("No version " + number + " of the form of " + serviceCode);
		}
		if (version.status() != Status.PUBLISHED && version.status() != Status.ARCHIVED) {
			throw new ServiceFormNotFoundException("Version " + number + " of the form of " + serviceCode
					+ " was never published");
		}
		return view(version);
	}

	/** Validates answers against one published form version, without throwing on invalid answers. */
	public FormValidation check(String serviceCode, int formVersion, @Nullable JsonNode answers) {
		return FormValidator.validate(getPublishedForm(serviceCode, formVersion).form(), answers);
	}

	/**
	 * Validates answers against the published form version the client rendered, and returns them
	 * with that version, for the request to store.
	 * @throws com.homeservice.api.catalogue.forms.InvalidFormAnswersException with every error, the
	 * same ones the TypeScript validator reports
	 * @throws ServiceFormNotFoundException if the version does not exist or was never published
	 */
	public AnsweredForm answer(String serviceCode, int formVersion, @Nullable JsonNode answers) {
		ServiceFormView form = getPublishedForm(serviceCode, formVersion);
		FormValidation.Valid valid = FormValidator.validate(form.form(), answers).orThrow();
		return new AnsweredForm(serviceCode, form.formVersion(), form.versionId(), valid.answers(), valid.dimensions());
	}

	/**
	 * Validates stored answers again against the form version they were given to, for example to
	 * recompute their pricing dimensions: the result does not depend on any later version.
	 */
	public AnsweredForm reanswer(ConfigVersionRef formVersion, JsonNode answers) {
		if (!CatalogueConfigTypes.FORM.name().equals(formVersion.type())) {
			throw new IllegalArgumentException("Not a form version: " + formVersion);
		}
		return answer(formVersion.key(), formVersion.number(), answers);
	}

	/** Every version of the service's form, oldest first: drafts, published and closed ones. */
	public List<ServiceFormView> history(String serviceCode) {
		MarketScope.require();
		return versions.history(CatalogueConfigTypes.FORM, serviceCode).stream().map(ServiceForms::view).toList();
	}

	/**
	 * Starts the next version of the service's form as a draft.
	 * @throws ServiceNotFoundException if the market has no service with this code
	 * @throws com.homeservice.api.administration.versioning.InvalidConfigContentException with every
	 * problem of the definition
	 * @throws com.homeservice.api.administration.versioning.ConfigVersionConflictException if the
	 * form already has an open draft
	 */
	@Transactional
	public ServiceFormView createDraft(String serviceCode, JsonNode definition, @Nullable String changeSummary,
			ConfigAction action) {
		requireService(serviceCode);
		return view(versions.createDraft(CatalogueConfigTypes.FORM, serviceCode, ConfigContent.of(definition),
				changeSummary, action));
	}

	/** Replaces a draft's definition. */
	@Transactional
	public ServiceFormView updateDraft(String serviceCode, UUID versionId, long expectedRevision, JsonNode definition,
			@Nullable String changeSummary, ConfigAction action) {
		requireVersionOf(serviceCode, versionId);
		return view(versions.updateDraft(CatalogueConfigTypes.FORM, versionId, expectedRevision,
				ConfigContent.of(definition), changeSummary, action));
	}

	/** Publishes a draft, in effect from {@code effectiveFrom}, or from now if {@code null}. */
	@Transactional
	public ServiceFormView publish(String serviceCode, UUID versionId, @Nullable Instant effectiveFrom,
			ConfigAction action) {
		requireVersionOf(serviceCode, versionId);
		return view(versions.publish(CatalogueConfigTypes.FORM, versionId, effectiveFrom, action));
	}

	private void requireService(String serviceCode) {
		MarketScope.require();
		if (!services.existsByCode(serviceCode)) {
			throw new ServiceNotFoundException(serviceCode);
		}
	}

	private void requireVersionOf(String serviceCode, UUID versionId) {
		MarketScope.require();
		boolean ofService = versions.find(CatalogueConfigTypes.FORM, versionId)
			.map(version -> version.key().equals(serviceCode))
			.orElse(false);
		if (!ofService) {
			throw new ServiceFormNotFoundException("No version " + versionId + " of the form of " + serviceCode);
		}
	}

	private static ServiceFormView view(ConfigVersion version) {
		if (version.schemaVersion() != 1) {
			throw new IllegalStateException("Unknown form format " + version.schemaVersion() + " of " + version.ref());
		}
		JsonNode definition = version.content().tree();
		return new ServiceFormView(version.key(), version.ref(), version.id(), version.status(), version.revision(),
				version.schemaVersion(), version.effectiveFrom(), definition, FormDefinition.parse(definition));
	}

}
