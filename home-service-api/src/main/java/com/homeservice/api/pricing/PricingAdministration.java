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
import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.administration.versioning.InvalidConfigContentException;
import com.homeservice.api.catalogue.CatalogueAdministration;
import com.homeservice.api.catalogue.ServiceForms;
import com.homeservice.api.catalogue.ServiceFormView;
import com.homeservice.api.catalogue.ServiceView;
import com.homeservice.api.catalogue.VariantView;
import com.homeservice.api.pricing.PricingConfigTypes.PriceBookType;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinitions;

import tools.jackson.databind.JsonNode;

/**
 * The pricing module's published API for Admin (Design §5.6, §9.1): editing a service's price
 * book as versioned configuration (P0.20, type {@code pricing.price-book}, key = the service
 * code), previewing prices, running the price test cases, and publishing.
 * <p>
 * <b>Maker-checker approval.</b> Every version is published through approval (Design §9.2, open
 * question Q5 in {@link PricingConfigTypes}): the maker sends it ({@link #submitForApproval}) and a
 * second staff member approves it ({@link #approve}). There is no direct publish.
 * <p>
 * <b>Price test cases</b> (Design §5.6) are run against the version: its own and every one of the
 * published version it would supersede ({@link #runTestCases}, {@link PriceTestRun}). A superseded
 * test case that is gone, has another input under the same name, can no longer be priced or gives
 * another price is a failure. Submitting refuses a version whose own test cases fail
 * ({@link PriceTestCasesFailedException}), so its expectations describe its own prices. The
 * superseded version's failures are the price changes the checker approves: {@link #approve}
 * takes the {@link PriceTestRun#fingerprint() fingerprint} of the run the checker reviewed and
 * refuses if the run now comes out differently, and the run's summary is recorded with the
 * submission and the approval in the status history and audit log. Replacing the test cases in
 * one version and changing the prices in the next is therefore visible to the checker at the
 * first step.
 * <p>
 * <b>Catalogue checks.</b> A price book's variants must be variants of the service, and its
 * dimensions must be dimensions of the service's form in effect when it takes effect, with the
 * same kind and codes, set by a question that is not marked sensitive
 * ({@link PriceBookFormCheck}); submitting and approving refuse a book that does not match, so no
 * rule can silently never apply. {@link PricingService} checks the same against the form version
 * a request answered.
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
	 * version other than this one, every test case of the latest such version. The checker
	 * reviews this run and passes its {@link PriceTestRun#fingerprint()} to {@link #approve}.
	 */
	public PriceTestRun runTestCases(String serviceCode, UUID versionId) {
		return testRun(require(serviceCode, versionId));
	}

	/**
	 * Sends a draft for maker-checker approval, in effect from {@code effectiveFrom} once
	 * approved, or from approval if {@code null}. Its content is frozen from now on. The test
	 * run's summary is recorded with the submission.
	 * @throws PriceTestCasesFailedException if one of the version's own test cases does not give
	 * its expected price; the version stays a draft for the maker to correct
	 * @throws InvalidConfigContentException if the book does not match the catalogue
	 */
	@Transactional
	public PriceBookVersionView submitForApproval(String serviceCode, UUID versionId, @Nullable Instant effectiveFrom,
			ConfigAction action) {
		ConfigVersion version = require(serviceCode, versionId);
		checkCatalogue(serviceCode, PriceBooks.read(version, currencies), effectiveFrom);
		PriceTestRun run = testRun(version);
		if (!run.ownTestCasesPassed()) {
			throw new PriceTestCasesFailedException(run);
		}
		return view(versions.submitForApproval(type.configType(), versionId, effectiveFrom, withRun(action, run)));
	}

	/**
	 * Approves a version awaiting approval, which publishes it, with the test run the checker
	 * reviewed ({@link #runTestCases}), whatever its failures: they are the price changes being
	 * approved. The run's summary is recorded with the approval. Never by one of its makers.
	 * @param reviewedTestRun the {@link PriceTestRun#fingerprint()} of the run the checker
	 * reviewed
	 * @throws ConfigVersionConflictException if the test run no longer comes out as reviewed, for
	 * example because the published version it supersedes changed; review it again
	 * @throws InvalidConfigContentException if the book no longer matches the catalogue
	 */
	@Transactional
	public PriceBookVersionView approve(String serviceCode, UUID versionId, String reviewedTestRun,
			ConfigAction action) {
		Objects.requireNonNull(reviewedTestRun, "reviewedTestRun");
		ConfigVersion version = require(serviceCode, versionId);
		Instant requested = version.requestedEffectiveFrom();
		Instant now = clock.instant();
		checkCatalogue(serviceCode, PriceBooks.read(version, currencies),
				(requested == null || requested.isBefore(now)) ? null : requested);
		PriceTestRun run = testRun(version);
		if (!run.fingerprint().equals(reviewedTestRun)) {
			throw new ConfigVersionConflictException("The price test run of " + version.ref()
					+ " is not the one reviewed; run the test cases again and review them");
		}
		ConfigVersion published = PriceBookApprovalGuard.approving(versionId,
				() -> versions.approve(type.configType(), versionId, withRun(action, run)));
		// The version store locked the key and the version: make sure nothing changed since the run.
		checkUnchangedSince(run, published);
		return view(published);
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
			Map<String, PriceBook.TestCase> own = book.testCases()
				.stream()
				.collect(Collectors.toMap(PriceBook.TestCase::name, testCase -> testCase));
			for (PriceBook.TestCase testCase : PriceBooks.read(superseded.get(), currencies).testCases()) {
				PriceBook.TestCase kept = own.get(testCase.name());
				if (kept == null) {
					results.add(notPriced(superseded.get(), testCase, PriceTestCaseResult.Outcome.REMOVED,
							"version " + version.number() + " has no test case of this name"));
				}
				else if (!kept.input().equals(testCase.input())) {
					results.add(notPriced(superseded.get(), testCase, PriceTestCaseResult.Outcome.INPUT_CHANGED,
							"version " + version.number() + " uses this name for another input"));
				}
				else {
					results.add(run(book, tested, version, testCase, superseded.get()));
				}
			}
		}
		return new PriceTestRun(tested, superseded.map(ConfigVersion::ref).orElse(null), results);
	}

	private static PriceTestCaseResult notPriced(ConfigVersion definedIn, PriceBook.TestCase testCase,
			PriceTestCaseResult.Outcome outcome, String problem) {
		return new PriceTestCaseResult(definedIn.ref(), testCase.name(), outcome, testCase.expectedTotal(), null,
				problem);
	}

	private static ConfigAction withRun(ConfigAction action, PriceTestRun run) {
		String reason = action.reason();
		return action.because((reason == null) ? run.summary() : reason + "\n" + run.summary());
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
			return notPriced(definedIn, testCase, PriceTestCaseResult.Outcome.NOT_PRICED,
					String.valueOf(ex.getMessage()));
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
		checkUnchangedSince(run, published.ref(), published.content().hash(),
				latestPublishedOtherThan(published).map(ConfigVersion::ref).orElse(null));
	}

	/**
	 * The version published has the content the run tested, and the version it supersedes is
	 * still the one the run compared it with.
	 * @throws ConfigVersionConflictException if not
	 */
	static void checkUnchangedSince(PriceTestRun run, ConfigVersionRef published, String publishedHash,
			@Nullable ConfigVersionRef supersededNow) {
		boolean sameContent = publishedHash.equals(run.tested().contentHash());
		boolean sameSuperseded = Objects.equals(supersededNow, run.supersedes());
		if (!sameContent || !sameSuperseded) {
			throw new ConfigVersionConflictException("Price book " + published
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
	 * effect at {@code effectiveFrom} (or now), as {@link PriceBookFormCheck} checks them.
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
				problems.addAll(PriceBookFormCheck.problems(book, form.get()));
			}
		}
		if (!problems.isEmpty()) {
			throw new InvalidConfigContentException(problems);
		}
	}

	private static PriceBookVersionView view(ConfigVersion version) {
		return new PriceBookVersionView(version.key(), version.ref(), version.id(), version.status(),
				version.revision(), version.effectiveFrom(), version.content().hash(), version.content().tree());
	}

}
