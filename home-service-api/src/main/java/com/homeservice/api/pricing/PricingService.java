package com.homeservice.api.pricing;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.catalogue.AnsweredForm;
import com.homeservice.api.catalogue.ServiceForms;
import com.homeservice.api.pricing.PricingConfigTypes.PriceBookType;
import com.homeservice.api.pricing.persistence.PriceSnapshotEntity;
import com.homeservice.api.pricing.persistence.PriceSnapshotRepository;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyDefinitions;

/**
 * The pricing module's published API for prices (Design §5.2, §5.6, §10.6): what a customer's
 * request costs, and the immutable price snapshots that offers, orders and payments keep. The
 * backend calculates every price; clients only display it.
 * <p>
 * <b>Versions.</b> A price is calculated with the service's price book version in effect now
 * ({@link #findPriceBookInEffect}). A snapshot records that version and its content hash, the
 * form version the answers were given to, the dimensions and the conditions, and
 * {@link #reproduce} calculates it again from exactly those, whatever has been published since.
 * <p>
 * <b>Answers.</b> A request carries an {@link AnsweredForm} from
 * {@link ServiceForms#answer}; its dimensions are checked again against its form version
 * ({@link ServiceForms#reanswer}), so a price is never calculated from dimensions the form would
 * not give.
 * <p>
 * <b>Market scope.</b> Works in the caller's {@link MarketScope} and never enters one; every
 * method throws {@link com.homeservice.api.shared.market.MarketScopeRequiredException} without a
 * current market.
 */
@Service
@Transactional(readOnly = true)
public class PricingService {

	private final ConfigVersions versions;

	private final PriceBookType type;

	private final CurrencyDefinitions currencies;

	private final ServiceForms forms;

	private final PriceSnapshotRepository snapshots;

	private final Clock clock;

	PricingService(ConfigVersions versions, PriceBookType type, CurrencyDefinitions currencies, ServiceForms forms,
			PriceSnapshotRepository snapshots, Clock clock) {
		this.versions = versions;
		this.type = type;
		this.currencies = currencies;
		this.forms = forms;
		this.snapshots = snapshots;
		this.clock = clock;
	}

	/** The service's price book version in effect at {@code at}, if it has one. */
	public Optional<PriceBookVersion> findPriceBookInEffect(String serviceCode, Instant at) {
		MarketScope.require();
		return versions.activeAt(type.configType(), serviceCode, at)
			.map(version -> new PriceBookVersion(version.ref(), version.content().hash()));
	}

	/**
	 * What a request costs now, with the price book version in effect. Nothing is stored; use
	 * {@link #createSnapshot} for a price an offer or order keeps.
	 * @throws PriceBookNotFoundException if the service has no price book in effect
	 * @throws InvalidPriceInputException if the request cannot be priced
	 */
	public PriceQuote quote(PriceRequest request) {
		Objects.requireNonNull(request, "request");
		MarketScope.require();
		checkAnswers(request.form());
		ConfigVersion version = inEffect(request.serviceCode(), clock.instant());
		return calculate(version, request.serviceCode(), request.input());
	}

	/**
	 * Prices a request with the price book version in effect now and stores the price as an
	 * immutable snapshot, with everything needed to calculate it again.
	 * @throws PriceBookNotFoundException if the service has no price book in effect
	 * @throws InvalidPriceInputException if the request cannot be priced
	 */
	@Transactional
	public PriceSnapshotView createSnapshot(PriceRequest request) {
		Objects.requireNonNull(request, "request");
		MarketScope.require();
		checkAnswers(request.form());
		Instant now = clock.instant();
		ConfigVersion version = inEffect(request.serviceCode(), now);
		PriceQuote quote = calculate(version, request.serviceCode(), request.input());
		CurrencyDefinition currency = currencies.require(quote.currency());
		PriceSnapshotEntity saved = snapshots.saveAndFlush(
				PriceSnapshots.entity(quote, version.id(), request.form(), now, request.conditions(), currency));
		return PriceSnapshots.view(saved, currency);
	}

	/**
	 * A stored snapshot, exactly as it was stored.
	 * @throws PriceSnapshotNotFoundException if the current market has no snapshot with this ID
	 */
	public PriceSnapshotView getSnapshot(UUID snapshotId) {
		PriceSnapshotEntity entity = load(snapshotId);
		return PriceSnapshots.view(entity, currencies.require(entity.getTotal().currency()));
	}

	/**
	 * Calculates a snapshot's price again from its stored price book version, dimensions and
	 * conditions. The result equals the stored quote, whatever has been published since: that is
	 * what lets an agreement's price be explained years later (Design §15.7).
	 * @throws PriceSnapshotNotFoundException if the current market has no snapshot with this ID
	 * @throws IllegalStateException if the stored version's content no longer has the stored hash
	 */
	public PriceQuote reproduce(UUID snapshotId) {
		PriceSnapshotEntity entity = load(snapshotId);
		ConfigVersionRef ref = new ConfigVersionRef(type.configType().name(), entity.getPriceBookKey(),
				entity.getPriceBookNumber());
		ConfigVersion version = versions.get(type.configType(), ref);
		if (!version.id().equals(entity.getPriceBookVersionId())
				|| !version.content().hash().equals(entity.getPriceBookHash())) {
			throw new IllegalStateException("Price book " + ref + " is not the version snapshot " + snapshotId
					+ " recorded");
		}
		PriceSnapshotView stored = PriceSnapshots.view(entity, currencies.require(entity.getTotal().currency()));
		return calculate(version, entity.getServiceCode(), stored.input());
	}

	private PriceSnapshotEntity load(UUID snapshotId) {
		Objects.requireNonNull(snapshotId, "snapshotId");
		MarketScope.require();
		return snapshots.findWithLinesById(snapshotId)
			.orElseThrow(() -> new PriceSnapshotNotFoundException(snapshotId));
	}

	private ConfigVersion inEffect(String serviceCode, Instant at) {
		return versions.activeAt(type.configType(), serviceCode, at)
			.orElseThrow(() -> new PriceBookNotFoundException("Service " + serviceCode + " has no price book in effect"));
	}

	/** The dimensions must be the ones the form version gives for the answers. */
	private void checkAnswers(AnsweredForm form) {
		AnsweredForm again = forms.reanswer(form.formVersion(), form.answers());
		if (!again.serviceCode().equals(form.serviceCode()) || !again.formVersionId().equals(form.formVersionId())
				|| !again.dimensions().equals(form.dimensions())) {
			throw new InvalidPriceInputException("The dimensions are not the ones form version " + form.formVersion()
					+ " gives for the answers");
		}
	}

	private PriceQuote calculate(ConfigVersion version, String serviceCode, PriceInput input) {
		if (version.status() != Status.PUBLISHED && version.status() != Status.ARCHIVED) {
			throw new PriceBookNotFoundException("Price book " + version.ref() + " was never published");
		}
		return PriceBooks.calculate(version, serviceCode, input, currencies);
	}

}
