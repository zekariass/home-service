package com.homeservice.api.catalogue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.administration.versioning.ConfigAction;
import com.homeservice.api.administration.versioning.ConfigVersionConflictException;
import com.homeservice.api.markets.MarketNotFoundException;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Publishes the ILLUSTRATIVE sample forms of the seed services at start-up: one file per market
 * and service, {@code catalogue/illustrative-forms/<market code>/<service code>.json}. A form is
 * published only while its service exists and is active and has no form version at all, so once
 * operations create a real version (or retire the sample service), nothing here runs again.
 * <p>
 * Forms are versioned configuration, which only the administration module's API writes, with its
 * status history and audit entries; a SQL seed migration could not, so the catalogue seed
 * migration creates the services and this class their forms. Instances starting together are
 * safe: the second one's draft is refused as a conflict (or by a unique constraint) and skipped.
 * Such a refusal counts as a concurrent publication only if the service has a form version
 * afterwards; otherwise the seed itself is broken (for example a foreign-key or check failure),
 * and the exception is rethrown so start-up reports it.
 * <p>
 * Only with {@code home-service.catalogue.illustrative-forms.enabled=true}, which the local and
 * test profiles set: staging and production never publish sample forms. The sample forms' bounds
 * (for example 2 to 10 hours, at most 10 bedrooms) are ILLUSTRATIVE as well, like the rest of the
 * seed catalogue.
 * OPEN-QUESTION (P0.21, https://github.com/zekariass/home-service/pull/29, "launch catalogue"):
 * the real forms and their bounds come with the launch catalogue; a minimum number of hours is a
 * pricing or scheduling rule (Design §5.2), not settled here.
 */
@Component
@ConditionalOnProperty(name = "home-service.catalogue.illustrative-forms.enabled", havingValue = "true")
class IllustrativeFormSeed {

	static final String LOCATION = "classpath*:catalogue/illustrative-forms/*/*.json";

	static final Actor SEED = Actor.system("catalogue-illustrative-seed");

	private static final Logger log = LoggerFactory.getLogger(IllustrativeFormSeed.class);

	private static final JsonMapper MAPPER = JsonMapper.builder().build();

	private final MarketService markets;

	private final CatalogueAdministration administration;

	private final ServiceForms forms;

	private final TransactionTemplate transactions;

	IllustrativeFormSeed(MarketService markets, CatalogueAdministration administration, ServiceForms forms,
			TransactionTemplate transactions) {
		this.markets = markets;
		this.administration = administration;
		this.forms = forms;
		this.transactions = transactions;
	}

	@EventListener(ApplicationReadyEvent.class)
	void publishIllustrativeForms() {
		Resource[] resources;
		try {
			resources = new PathMatchingResourcePatternResolver().getResources(LOCATION);
		}
		catch (IOException ex) {
			throw new UncheckedIOException("Cannot list the illustrative forms", ex);
		}
		for (Resource resource : resources) {
			String[] parts = describe(resource).split("/");
			if (parts.length < 2) {
				continue;
			}
			String marketCode = parts[parts.length - 2];
			String serviceCode = parts[parts.length - 1].replaceFirst("\\.json$", "");
			UUID marketId;
			try {
				marketId = markets.getActiveMarket(marketCode).id();
			}
			catch (MarketNotFoundException ex) {
				continue;
			}
			JsonNode definition = read(resource);
			MarketScope.run(marketId, () -> publish(marketCode, serviceCode, definition));
		}
	}

	/** Publishes one form, in the caller's market scope. Package-private for tests. */
	void publish(String marketCode, String serviceCode, JsonNode definition) {
		try {
			transactions.executeWithoutResult(status -> {
				ServiceView service;
				try {
					service = administration.getService(serviceCode);
				}
				catch (ServiceNotFoundException ex) {
					return;
				}
				if (!service.active() || !forms.history(serviceCode).isEmpty()) {
					return;
				}
				ConfigAction action = ConfigAction.by(SEED, "illustrative-seed");
				ServiceFormView draft = forms.createDraft(serviceCode, definition,
						"Illustrative sample form (P0.21 seed), not a launch form", action);
				forms.publish(serviceCode, draft.versionId(), null, action);
				log.info("Published the illustrative form of {} in {}", serviceCode, marketCode);
			});
		}
		catch (ConfigVersionConflictException | DataIntegrityViolationException ex) {
			boolean publishedByAnother;
			try {
				publishedByAnother = hasFormVersion(serviceCode);
			}
			catch (RuntimeException checkFailed) {
				// The refusal stays the failure to report; the failed check travels with it.
				ex.addSuppressed(checkFailed);
				throw ex;
			}
			if (!publishedByAnother) {
				// Nobody else published it: the refusal is the seed's own failure, not a race.
				throw ex;
			}
			log.info("The illustrative form of {} in {} is being published by another instance", serviceCode,
					marketCode);
		}
	}

	/** Whether the service has any form version now, read in a new transaction after the refused one. */
	private boolean hasFormVersion(String serviceCode) {
		return Boolean.TRUE.equals(transactions.execute(status -> !forms.history(serviceCode).isEmpty()));
	}

	private static String describe(Resource resource) {
		try {
			return resource.getURI().toString();
		}
		catch (IOException ex) {
			throw new UncheckedIOException("Cannot locate " + resource, ex);
		}
	}

	private static JsonNode read(Resource resource) {
		try (var input = resource.getInputStream()) {
			return MAPPER.readTree(input);
		}
		catch (IOException ex) {
			throw new UncheckedIOException("Cannot read " + resource, ex);
		}
	}

}
