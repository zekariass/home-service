package com.homeservice.api.pricing;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
import com.homeservice.api.catalogue.ServiceFormView;
import com.homeservice.api.catalogue.ServiceForms;
import com.homeservice.api.catalogue.forms.DimensionValue;
import com.homeservice.api.catalogue.forms.PricingDimensions;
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
 * form version the answers were given to, the dimensions the book declares and the conditions,
 * and {@link #reproduce} calculates it again from exactly those, whatever has been published
 * since, and refuses if that does not give the stored price.
 * <p>
 * <b>Answers.</b> A request carries an {@link AnsweredForm} from
 * {@link ServiceForms#answer}; its dimensions are checked again against its form version
 * ({@link ServiceForms#reanswer}), so a price is never calculated from dimensions the form would
 * not give. The price book in effect must also fit that form version ({@link PriceBookFormCheck}):
 * a book that reads a dimension the version does not give is refused with
 * {@link PriceBookFormMismatchException} instead of silently leaving that charge out.
 * <p>
 * <b>Form versions.</b> Answers to any published version of the service's form are accepted, the
 * one in effect, a superseded or archived one, or a scheduled one, as
 * {@link ServiceForms#answer} accepts them. OPEN-QUESTION (P0.23,
 * https://github.com/zekariass/home-service/pull/33, Q12): whether a request priced now may use
 * answers to a superseded or scheduled form version is booking's decision, not yet made; the
 * check above keeps such a price from silently dropping a charge either way.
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
	 * @throws PriceBookFormMismatchException if the price book does not fit the answers' form
	 * version
	 * @throws InvalidPriceInputException if the request cannot be priced
	 */
	public PriceQuote quote(PriceRequest request) {
		Objects.requireNonNull(request, "request");
		MarketScope.require();
		checkAnswers(request.form());
		ConfigVersion version = inEffect(request.serviceCode(), clock.instant());
		return price(version, request);
	}

	/**
	 * Prices a request with the price book version in effect now and stores the price as an
	 * immutable snapshot, with everything needed to calculate it again. Of the answers' pricing
	 * dimensions it stores only those the price book declares: they are all the price was
	 * calculated from, and a dimension the book does not read, for example one set by a
	 * sensitive question, is never kept in the snapshot, which cannot be changed or deleted.
	 * @throws PriceBookNotFoundException if the service has no price book in effect
	 * @throws PriceBookFormMismatchException if the price book does not fit the answers' form
	 * version
	 * @throws InvalidPriceInputException if the request cannot be priced
	 */
	@Transactional
	public PriceSnapshotView createSnapshot(PriceRequest request) {
		Objects.requireNonNull(request, "request");
		MarketScope.require();
		checkAnswers(request.form());
		Instant now = clock.instant();
		ConfigVersion version = inEffect(request.serviceCode(), now);
		PriceBook book = bookFor(version, request);
		PriceQuote quote = PriceBooks.calculate(book, version, request.serviceCode(), request.input());
		CurrencyDefinition currency = currencies.require(quote.currency());
		PriceSnapshotEntity saved = snapshots.saveAndFlush(PriceSnapshots.entity(quote, version.id(), request.form(),
				declaredDimensions(book, request.form().dimensions()), now, request.conditions(), currency));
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
	 * conditions, and checks that it equals the stored quote, lines and total included, whatever
	 * has been published since: that is what lets an agreement's price be explained years later
	 * (Design §15.7).
	 * @throws PriceSnapshotNotFoundException if the current market has no snapshot with this ID
	 * @throws PriceSnapshotNotReproducibleException if the calculation does not give the stored
	 * quote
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
		requirePublished(version);
		PriceQuote again = PriceBooks.calculate(version, entity.getServiceCode(), stored.input(), currencies);
		List<String> differences = differences(stored.quote(), again);
		if (!differences.isEmpty()) {
			throw new PriceSnapshotNotReproducibleException(snapshotId, differences);
		}
		return again;
	}

	/** What differs between a stored quote and one calculated again, without amounts. */
	static List<String> differences(PriceQuote stored, PriceQuote again) {
		List<String> differences = new ArrayList<>();
		if (!stored.priceBook().equals(again.priceBook())) {
			differences.add("price book");
		}
		if (!stored.serviceCode().equals(again.serviceCode()) || !stored.variantCode().equals(again.variantCode())) {
			differences.add("service or variant");
		}
		if (!stored.rounding().equals(again.rounding())) {
			differences.add("rounding");
		}
		int lines = Math.max(stored.lines().size(), again.lines().size());
		for (int i = 0; i < lines; i++) {
			PriceLine before = (i < stored.lines().size()) ? stored.lines().get(i) : null;
			PriceLine after = (i < again.lines().size()) ? again.lines().get(i) : null;
			if (before == null || !before.equals(after)) {
				differences.add("line " + i + " (" + ((before != null) ? before.rule() : after.rule()) + ")");
			}
		}
		if (!stored.total().equals(again.total())) {
			differences.add("total");
		}
		return differences;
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

	/** Prices a request with a published version, if the version fits the answers' form version. */
	private PriceQuote price(ConfigVersion version, PriceRequest request) {
		return PriceBooks.calculate(bookFor(version, request), version, request.serviceCode(), request.input());
	}

	/** The published version's price book, if it fits the answers' form version. */
	private PriceBook bookFor(ConfigVersion version, PriceRequest request) {
		requirePublished(version);
		PriceBook book = PriceBooks.read(version, currencies);
		ServiceFormView form = forms.getPublishedForm(request.serviceCode(), request.form().formVersion().number());
		List<String> problems = PriceBookFormCheck.problems(book, form);
		if (!problems.isEmpty()) {
			throw new PriceBookFormMismatchException(
					"Price book " + version.ref() + " cannot price answers to form " + form.formVersion(), problems);
		}
		return book;
	}

	/** The dimensions the book declares, the only ones a price is calculated from. */
	static PricingDimensions declaredDimensions(PriceBook book, PricingDimensions dimensions) {
		Map<String, DimensionValue> declared = new HashMap<>(dimensions.values());
		declared.keySet().retainAll(book.dimensions().keySet());
		return new PricingDimensions(declared);
	}

	private static void requirePublished(ConfigVersion version) {
		if (version.status() != Status.PUBLISHED && version.status() != Status.ARCHIVED) {
			throw new PriceBookNotFoundException("Price book " + version.ref() + " was never published");
		}
	}

}
