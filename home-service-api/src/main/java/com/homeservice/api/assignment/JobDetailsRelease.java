package com.homeservice.api.assignment;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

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
 * household's details is added here. The safeguarding clearance of enhanced-tier details
 * (support.yaml, P1.S1) is part of {@link #decide}, and {@link ProviderJobService} records each read
 * of such details in the access log before it returns them.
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

	private final MarketSettings markets;

	private final SafeguardingGate safeguarding;

	JobDetailsRelease(ProviderEligibilityService eligibility, MarketSettings markets,
			SafeguardingGate safeguarding) {
		this.eligibility = eligibility;
		this.markets = markets;
		this.safeguarding = safeguarding;
	}

	/** When a job's details are released, and when the app must delete them. */
	record Window(Instant availableFrom, Instant retainUntil) {

		static Window of(OccurrenceView occurrence, AssignmentProperties.Jobs jobs) {
			return new Window(occurrence.startsAt().minus(jobs.detailsReleaseBefore()),
					occurrence.endsAt().plus(jobs.detailsRetainAfterVisit()));
		}

	}

	/** What the provider may receive of a job's details now ({@link #decide}). */
	enum Release {

		/** Nothing: the details are withheld. */
		WITHHELD,

		/** The details, which are not sensitive household details (a standard-tier job). */
		RELEASED,

		/**
		 * The details of an enhanced-tier job: the child's or elderly person's details (support.yaml
		 * Q11), shown only after the access is recorded in the access log.
		 */
		RELEASED_LOGGED;

		boolean released() {
			return this != WITHHELD;
		}

	}

	/**
	 * What the provider may receive of this job's details now: nothing unless ACTIVE (not SUSPENDED)
	 * and eligible for the service (Q7); for a visit whose recorded or current risk tier needs a
	 * meet-and-greet (the enhanced-safeguarding tier, and any tier not configured as exempt), only
	 * while the provider is cleared for its safeguarding requirements with the household
	 * ({@link SafeguardingGate}; support.yaml Q9: a lapse withholds them at once), and then each read
	 * is recorded in the access log (RELEASED_LOGGED). Fail-closed: a check that cannot be answered
	 * withholds them.
	 * @param customerId the agreement's recipient customer, the household (support.yaml Q5)
	 * @param forPlacement whether the agreement is a placement
	 */
	Release decide(ProviderCandidateView provider, AgreedServiceView service, UUID customerId, boolean forPlacement) {
		if (provider.status() != ProviderStatus.ACTIVE) {
			return Release.WITHHELD;
		}
		try {
			// Read without a lookup that throws: a service no longer active withholds them.
			Optional<String> current = this.safeguarding.currentTier(service.serviceCode());
			if (current.isEmpty()) {
				return Release.WITHHELD;
			}
			String currentTier = current.get();
			if (!this.eligibility.check(provider.id(), service.serviceCode()).eligible()) {
				return Release.WITHHELD;
			}
			if (!this.markets.needsMeetAndGreet(service.riskTierCode(), currentTier)) {
				return Release.RELEASED;
			}
			return this.safeguarding.cleared(service.serviceCode(), service.riskTierCode(), customerId, forPlacement,
					provider.id()) ? Release.RELEASED_LOGGED
					: Release.WITHHELD;
		}
		catch (RuntimeException ex) {
			log.warn("Withholding job details: the eligibility of provider {} could not be checked ({})", provider.id(),
					ex.getClass().getName());
			return Release.WITHHELD;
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
