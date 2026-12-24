package com.homeservice.api.pricing;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.versioning.ConfigAction;
import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersionConflictException;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.administration.versioning.InvalidConfigContentException;
import com.homeservice.api.catalogue.CatalogueAdministration;
import com.homeservice.api.catalogue.ServiceForms;
import com.homeservice.api.catalogue.ServiceFormView;
import com.homeservice.api.catalogue.ServiceView;
import com.homeservice.api.catalogue.VariantView;
import com.homeservice.api.catalogue.forms.DimensionSpec;
import com.homeservice.api.pricing.PricingConfigTypes.PriceBookType;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinitions;

import tools.jackson.databind.JsonNode;

/**
 * The pricing module's published API for Admin (Design §5.6, §9.1): editing a service's price
 * book as versioned configuration (P0.20, type {@code pricing.price-book}, key = the service
 * code), previewing prices, running the price test cases, and publishing.
 * <p>
 * <b>Price test cases block publishing</b> (Design §5.6). {@link #publish} runs the version's own
 * test cases and those of the published version it would supersede ({@link #runTestCases}), and
 * refuses with {@link PriceTestCasesFailedException} when any of them does not give its expected
 * price. Such a version is published only through maker-checker approval:
 * {@link #submitForApproval}, then {@link #approve} by a second staff member, who sees the same
 * test run. Running the superseded version's test cases as well means a covered price cannot
 * change without approval, even when the maker edits the expected price in the draft.
 * <p>
 * <b>Catalogue checks.</b> A price book's variants must be variants of the service, and its
 * dimensions must be dimensions of the service's form in effect when it takes effect, with the
 * same kind and codes; publishing, submitting and approving refuse a book that does not match,
 * so no rule can silently never apply.
 * <p>
 * The preview ({@link #preview}) prices an input with any version, a draft included, without
 * storing anything. There is no HTTP endpoint yet: Admin endpoints follow once staff sign-in and
 * permissions exist (P0.12).
 * <p>
 * <b>Market scope.</b> Works in the caller's {@link MarketScope} and never enters one.
 */
@Service
@Transactional(readOnly = true)
public class PricingAdministration {

	private final ConfigVersions versions;

	private final PriceBookType type;

	private final CurrencyDefinitions currencies;

	private final CatalogueAdministration catalogue;

	private final ServiceForms forms;

	private final Clock clock;

	PricingAdministration(ConfigVersions versions, PriceBookType type, CurrencyDefinitions currencies,
			CatalogueAdministration catalogue, ServiceForms forms, Clock clock) {
		this.versions = versions;
		this.type = type;
		this.currencies = currencies;
		this.catalogue = catalogue;
		this.forms = forms;
		this.clock = clock;
	}

	/**
	 * Starts the next version of the service's price book as a draft.
	 * @throws com.homeservice.api.catalogue.ServiceNotFoundException if the market has no such
	 * service
	 * @throws InvalidConfigContentException with every problem of the content, or a variant the
	 * service does not have
	 * @throws ConfigVersionConflictException if the price book already has an open version
	 */
	@Transactional
	public PriceBookVersionView createDraft(String serviceCode, JsonNode content, @Nullable String changeSummary,
			ConfigAction action) {
		ServiceView service = catalogue.getService(serviceCode);
		ConfigVersion draft = versions.createDraft(type.configType(), serviceCode, ConfigContent.of(content),
				changeSummary, action);
		checkVariants(service, PriceBooks.read(draft, currencies));
		return view(draft);
	}

	/**
	 * Replaces a draft's content.
	 * @param expectedRevision the revision the editor read
	 */
	@Transactional
	public PriceBookVersionView updateDraft(String serviceCode, UUID versionId, long expectedRevision,
			JsonNode content, @Nullable String changeSummary, ConfigAction action) {
		ServiceView service = catalogue.getService(serviceCode);
		require(serviceCode, versionId);
		ConfigVersion draft = versions.updateDraft(type.configType(), versionId, expectedRevision,
				ConfigContent.of(content), changeSummary, action);
		checkVariants(service, PriceBooks.read(draft, currencies));
		return view(draft);
	}

	/** One version of the service's price book, in any status. */
	public PriceBookVersionView get(String serviceCode, UUID versionId) {
		return view(require(serviceCode, versionId));
	}

	/** Every version of the service's price book, oldest first. */
	public List<PriceBookVersionView> history(String serviceCode) {
		MarketScope.require();
		return versions.history(type.configType(), serviceCode).stream().map(PricingAdministration::view).toList();
	}

	/**
	 * The price one version gives an input: the Admin price preview. Works with any version, a
	 * draft included, and stores nothing.
	 * @throws InvalidPriceInputException if the version cannot price the input
	 */
	public PriceQuote preview(String serviceCode, UUID versionId, PriceInput input) {
		Objects.requireNonNull(input, "input");
		return PriceBooks.calculate(require(serviceCode, versionId), serviceCode, input, currencies);
	}

	/**
	 * Runs the price test cases against a version: its own and, if the price book has a published
	 * version other than this one, those of the latest such version.
	 */
	public PriceTestRun runTestCases(String serviceCode, UUID versionId) {
		return testRun(require(serviceCode, versionId));
	}

	/**
	 * Publishes a draft directly, in effect from {@code effectiveFrom}, or from now if
	 * {@code null}, if every price test case gives its expected price and the book matches the
	 * catalogue.
	 * @throws PriceTestCasesFailedException if a test case does not; the version stays a draft
	 * and can be sent for approval instead
	 * @throws InvalidConfigContentException if the book does not match the service's variants or
	 * its form in effect at {@code effectiveFrom}
	 */
	@Transactional
	public PriceBookVersionView publish(String serviceCode, UUID versionId, @Nullable Instant effectiveFrom,
			ConfigAction action) {
		ConfigVersion version = require(serviceCode, versionId);
		checkCatalogue(serviceCode, PriceBooks.read(version, currencies), effectiveFrom);
		PriceTestRun run = testRun(version);
		if (!run.passed()) {
			throw new PriceTestCasesFailedException(run);
		}
		ConfigVersion published = versions.publish(type.configType(), versionId, effectiveFrom, action);
		// The version store locked the key and the version: make sure nothing changed since the run.
		checkUnchangedSince(run, published);
		return view(published);
	}

	/**
	 * Sends a draft for maker-checker approval, for example because a price test case fails. Its
	 * content is frozen from now on.
	 * @throws InvalidConfigContentException if the book does not match the catalogue
	 */
	@Transactional
	public PriceBookVersionView submitForApproval(String serviceCode, UUID versionId, @Nullable Instant effectiveFrom,
			ConfigAction action) {
		ConfigVersion version = require(serviceCode, versionId);
		checkCatalogue(serviceCode, PriceBooks.read(version, currencies), effectiveFrom);
		return view(versions.submitForApproval(type.configType(), versionId, effectiveFrom, action));
	}

	/**
	 * Approves a version awaiting approval, which publishes it, whatever its test run: the
	 * approver has seen it ({@link #runTestCases}). Never by one of its makers.
	 * @throws InvalidConfigContentException if the book no longer matches the catalogue
	 */
	@Transactional
	public PriceBookVersionView approve(String serviceCode, UUID versionId, ConfigAction action) {
		ConfigVersion version = require(serviceCode, versionId);
		Instant requested = version.requestedEffectiveFrom();
		Instant now = clock.instant();
		checkCatalogue(serviceCode, PriceBooks.read(version, currencies),
				(requested == null || requested.isBefore(now)) ? null : requested);
		return view(versions.approve(type.configType(), versionId, action));
	}

	/** Refuses a version awaiting approval; the action's reason is required. */
	@Transactional
	public PriceBookVersionView reject(String serviceCode, UUID versionId, ConfigAction action) {
		require(serviceCode, versionId);
		return view(versions.reject(type.configType(), versionId, action));
	}

	/** Abandons a draft. */
	@Transactional
	public PriceBookVersionView discard(String serviceCode, UUID versionId, ConfigAction action) {
		require(serviceCode, versionId);
		return view(versions.discard(type.configType(), versionId, action));
	}

	private ConfigVersion require(String serviceCode, UUID versionId) {
		Objects.requireNonNull(serviceCode, "serviceCode");
		Objects.requireNonNull(versionId, "versionId");
		MarketScope.require();
		return versions.find(type.configType(), versionId)
			.filter(version -> version.key().equals(serviceCode))
			.orElseThrow(() -> new PriceBookNotFoundException(
					"No version " + versionId + " of the price book of " + serviceCode));
	}

	private PriceTestRun testRun(ConfigVersion version) {
		PriceBook book = PriceBooks.read(version, currencies);
		PriceBookVersion tested = PriceBooks.versionOf(version);
		List<PriceTestCaseResult> results = new ArrayList<>();
		for (PriceBook.TestCase testCase : book.testCases()) {
			results.add(run(book, tested, version, testCase, version));
		}
		Optional<ConfigVersion> superseded = latestPublishedOtherThan(version);
		if (superseded.isPresent()) {
			for (PriceBook.TestCase testCase : PriceBooks.read(superseded.get(), currencies).testCases()) {
				results.add(run(book, tested, version, testCase, superseded.get()));
			}
		}
		return new PriceTestRun(tested, superseded.map(ConfigVersion::ref).orElse(null), results);
	}

	private PriceTestCaseResult run(PriceBook book, PriceBookVersion tested, ConfigVersion version,
			PriceBook.TestCase testCase, ConfigVersion definedIn) {
		PriceQuote actual;
		try {
			actual = PriceCalculator.calculate(book, tested, version.key(), testCase.input());
		}
		catch (InvalidPriceInputException | IllegalArgumentException ex) {
			// A superseded version's test case can name a variant, dimension or currency this one
			// no longer has.
			return new PriceTestCaseResult(definedIn.ref(), testCase.name(), PriceTestCaseResult.Outcome.NOT_PRICED,
					testCase.expectedTotal(), null, ex.getMessage());
		}
		PriceTestCaseResult.Outcome outcome = testCase.matches(actual) ? PriceTestCaseResult.Outcome.PASSED
				: PriceTestCaseResult.Outcome.CHANGED;
		return new PriceTestCaseResult(definedIn.ref(), testCase.name(), outcome, testCase.expectedTotal(), actual,
				null);
	}

	private Optional<ConfigVersion> latestPublishedOtherThan(ConfigVersion version) {
		return versions.history(type.configType(), version.key())
			.stream()
			.filter(other -> other.status() == Status.PUBLISHED && !other.id().equals(version.id()))
			.max(Comparator.comparingInt(ConfigVersion::number));
	}

	private void checkUnchangedSince(PriceTestRun run, ConfigVersion published) {
		boolean sameContent = published.content().hash().equals(run.tested().contentHash());
		boolean sameSuperseded = Objects.equals(latestPublishedOtherThan(published).map(ConfigVersion::ref).orElse(null),
				run.supersedes());
		if (!sameContent || !sameSuperseded) {
			throw new ConfigVersionConflictException("Price book " + published.ref()
					+ " or its published versions changed while its price test cases ran; run them again");
		}
	}

	private void checkVariants(ServiceView service, PriceBook book) {
		List<String> problems = variantProblems(service, book);
		if (!problems.isEmpty()) {
			throw new InvalidConfigContentException(problems);
		}
	}

	private static List<String> variantProblems(ServiceView service, PriceBook book) {
		Set<String> variants = service.variants().stream().map(VariantView::code).collect(Collectors.toSet());
		return book.variants()
			.stream()
			.filter(code -> !variants.contains(code))
			.sorted()
			.map(code -> "/variants: '" + code + "' is not an active variant of service " + service.code())
			.toList();
	}

	/**
	 * The book's variants are the service's, and its dimensions are dimensions of the form in
	 * effect at {@code effectiveFrom} (or now), with the same kind and with the codes its rules
	 * test.
	 */
	private void checkCatalogue(String serviceCode, PriceBook book, @Nullable Instant effectiveFrom) {
		List<String> problems = new ArrayList<>(variantProblems(catalogue.getService(serviceCode), book));
		Instant at = (effectiveFrom != null) ? effectiveFrom : clock.instant();
		if (!book.dimensions().isEmpty()) {
			Optional<ServiceFormView> form = forms.findFormInEffectAt(serviceCode, at);
			if (form.isEmpty()) {
				problems.add("/dimensions: service " + serviceCode + " has no form in effect at " + at
						+ " to give these dimensions; publish its form first");
			}
			else {
				problems.addAll(dimensionProblems(book, form.get()));
			}
		}
		if (!problems.isEmpty()) {
			throw new InvalidConfigContentException(problems);
		}
	}

	private static List<String> dimensionProblems(PriceBook book, ServiceFormView form) {
		Map<String, DimensionSpec> specs = form.form()
			.dimensions()
			.stream()
			.collect(Collectors.toMap(DimensionSpec::key, spec -> spec));
		List<String> problems = new ArrayList<>();
		book.dimensions().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
			DimensionSpec spec = specs.get(entry.getKey());
			if (spec == null) {
				problems.add("/dimensions/" + entry.getKey() + ": form " + form.formVersion()
						+ " has no such dimension");
			}
			else if (spec.kind() != entry.getValue()) {
				problems.add("/dimensions/" + entry.getKey() + ": form " + form.formVersion() + " gives a "
						+ spec.kind() + ", not a " + entry.getValue());
			}
		});
		for (PriceBook.Rule rule : book.rules()) {
			if (rule instanceof PriceBook.ConditionalRule conditional) {
				for (PriceBook.DimensionTest test : conditional.when().dimensions()) {
					DimensionSpec spec = specs.get(test.dimension());
					Set<String> codes = switch (test) {
						case PriceBook.CodeIn in -> in.codes();
						case PriceBook.CodesInclude includes -> Set.of(includes.code());
						default -> Set.of();
					};
					if (spec == null) {
						continue;
					}
					codes.stream()
						.filter(code -> !spec.codes().contains(code))
						.sorted()
						.forEach(code -> problems.add("rule " + rule.code() + ": dimension '" + test.dimension()
								+ "' of form " + form.formVersion() + " has no code '" + code + "'"));
				}
			}
		}
		return problems;
	}

	private static PriceBookVersionView view(ConfigVersion version) {
		return new PriceBookVersionView(version.key(), version.ref(), version.id(), version.status(),
				version.revision(), version.effectiveFrom(), version.content().hash(), version.content().tree());
	}

}
