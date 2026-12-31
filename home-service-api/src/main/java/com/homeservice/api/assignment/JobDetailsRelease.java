package com.homeservice.api.assignment;

import java.time.Instant;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.homeservice.api.catalogue.CatalogueService;
import com.homeservice.api.provider.ProviderCandidateView;
import com.homeservice.api.provider.ProviderEligibilityService;
import com.homeservice.api.provider.ProviderStatus;
import com.homeservice.api.scheduling.agreement.AgreedServiceView;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceView;

/**
 * Whether an accepted provider is shown a job's details now (assignment.yaml CUSTOMER DATA IN
 * OFFERS AND JOBS, COMMITTED WORK WHEN THE PROVIDER OR THEIR TIME CHANGES; Design §7.2, §12.2): the
 * one place {@code getMyJob} and {@code listMyJobs} decide it, so every rule about releasing a
 * household's details is added here. The safeguarding clearance and the access log of
 * enhanced-tier details (support.yaml, P1.S1) extend {@link #mayReceive}, and the recording of each
 * read goes where {@link ProviderJobService} builds the details it released.
 * <p>
 * The details are shown from {@code detailsAvailableFrom} ({@code startsAt} minus
 * {@code jobDetailsReleaseHoursBefore}) until the visit ends or {@code offlineRetainUntil}
 * ({@code endsAt} plus {@code jobDetailsRetainAfterVisitHours}) passes, and never to a provider who
 * is SUSPENDED or no longer eligible for the service, whatever its risk tier (Q7). Fail-closed: when
 * eligibility cannot be established, the details are withheld.
 */
@Component
class JobDetailsRelease {

	private static final Logger log = LoggerFactory.getLogger(JobDetailsRelease.class);

	/** The occurrence statuses after which a job's details are no longer shown. */
	static final Set<OccurrenceStatus> ENDED = Set.of(OccurrenceStatus.COMPLETED, OccurrenceStatus.MISSED,
			OccurrenceStatus.NO_ACCESS, OccurrenceStatus.SKIPPED, OccurrenceStatus.RESCHEDULED,
			OccurrenceStatus.CANCELLED);

	private final ProviderEligibilityService eligibility;

	private final CatalogueService catalogue;

	private final MarketSettings markets;

	JobDetailsRelease(ProviderEligibilityService eligibility, CatalogueService catalogue, MarketSettings markets) {
		this.eligibility = eligibility;
		this.catalogue = catalogue;
		this.markets = markets;
	}

	/** When a job's details are released, and when the app must delete them. */
	record Window(Instant availableFrom, Instant retainUntil) {

		static Window of(OccurrenceView occurrence, AssignmentProperties.Jobs jobs) {
			return new Window(occurrence.startsAt().minus(jobs.detailsReleaseBefore()),
					occurrence.endsAt().plus(jobs.detailsRetainAfterVisit()));
		}

	}

	/**
	 * Whether the provider may receive the details of this job now: ACTIVE (not SUSPENDED), eligible
	 * for the service (Q7), and, for a visit whose recorded or current risk tier needs a meet-and-greet
	 * (the enhanced-safeguarding tier, and any tier not configured as exempt), never until P1.S1
	 * decides it with the provider's safeguarding clearance and records the read in the access log
	 * (support.yaml). Fail-closed: a check that cannot be answered withholds them.
	 */
	boolean mayReceive(ProviderCandidateView provider, AgreedServiceView service) {
		if (provider.status() != ProviderStatus.ACTIVE) {
			return false;
		}
		try {
			String currentTier = this.catalogue.getActiveService(service.serviceCode()).riskTier().code();
			if (this.markets.needsMeetAndGreet(service.riskTierCode(), currentTier)) {
				// Fail-closed until P1.S1: its safeguarding clearance (SafeguardingClearanceSource) and
				// its access log of enhanced-tier details (SensitiveDetailsAccessRecorder) decide here.
				return false;
			}
			return this.eligibility.check(provider.id(), service.serviceCode()).eligible();
		}
		catch (RuntimeException ex) {
			log.warn("Withholding job details: the eligibility of provider {} could not be checked ({})", provider.id(),
					ex.getClass().getName());
			return false;
		}
	}

	/**
	 * The job's details status now. ENDED first (the app deletes what it kept), then WITHHELD for a
	 * provider who may not receive them, then NOT_YET_RELEASED before the window, else RELEASED, or
	 * WITHHELD when the agreement's job card has nothing to show (no first name of the person at home,
	 * which the contract's MyJobDetails requires).
	 */
	static MyJobDetailsStatus status(OccurrenceView occurrence, Window window, boolean mayReceive,
			boolean detailsKnown, Instant now) {
		if (ENDED.contains(occurrence.status()) || !now.isBefore(window.retainUntil())) {
			return MyJobDetailsStatus.ENDED;
		}
		if (!mayReceive) {
			return MyJobDetailsStatus.WITHHELD;
		}
		if (now.isBefore(window.availableFrom())) {
			return MyJobDetailsStatus.NOT_YET_RELEASED;
		}
		return detailsKnown ? MyJobDetailsStatus.RELEASED : MyJobDetailsStatus.WITHHELD;
	}

	/**
	 * The customer's notes with what looks like contact details masked (assignment.yaml MyJobDetails
	 * {@code customerNotes}; the provider never gets the customer's contact details): every email
	 * address, letter by letter, and every run of at least {@code minDigits} digits, digit by digit.
	 * A run is decimal digits of any script, with an optional leading plus and the separators people
	 * write in phone numbers between them: spaces of any kind, dots, commas, underscores, slashes,
	 * brackets and dashes of any kind. The rule is ILLUSTRATIVE ({@link AssignmentProperties.Jobs}).
	 */
	static @Nullable String maskPhoneNumbers(@Nullable String notes, int minDigits) {
		if (notes == null) {
			return null;
		}
		String withoutEmails = replaceEach(EMAIL, notes, email -> email.replaceAll("[^@.]", "*"));
		return replaceEach(PHONE_LIKE, withoutEmails, run -> {
			long digits = run.codePoints().filter(Character::isDigit).count();
			return (digits >= minDigits) ? run.replaceAll("\\p{Nd}", "*") : run;
		});
	}

	private static String replaceEach(Pattern pattern, String text, UnaryOperator<String> replacement) {
		Matcher matcher = pattern.matcher(text);
		StringBuilder replaced = new StringBuilder();
		while (matcher.find()) {
			matcher.appendReplacement(replaced, Matcher.quoteReplacement(replacement.apply(matcher.group())));
		}
		matcher.appendTail(replaced);
		return replaced.toString();
	}

	/** A run of digits with the separators people write in phone numbers between them. */
	private static final Pattern PHONE_LIKE = Pattern
		.compile("\\+?\\p{Nd}(?:[\\p{Zs}\\s.,_/()\\p{Pd}]*\\p{Nd})*");

	/** An email address: a local part, an at sign and a domain with at least one dot. */
	private static final Pattern EMAIL = Pattern
		.compile("[\\p{L}\\p{N}._%+\\-]+@[\\p{L}\\p{N}\\-]+(?:\\.[\\p{L}\\p{N}\\-]+)+");

}
