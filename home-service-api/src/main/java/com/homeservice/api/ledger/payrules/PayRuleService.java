package com.homeservice.api.ledger.payrules;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.administration.versioning.ConfigVersionNotFoundException;
import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.markets.BusinessCalendarService;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinitions;

/**
 * The pay book's published API (Design §10.8, §7.5): which pay-book version is in force, and what
 * an assignment pays under it. The assignment, fulfilment and ledger modules call it: assignment
 * to show pay up front on a job offer, ledger (P1.F1) to record the earning of completed or
 * late-cancelled work.
 * <p>
 * <b>Versions.</b> New work takes the version in force with {@link #activeAt} and stores its
 * {@link PayBookVersion#ref() ref}. Everything after that evaluates the stored ref with
 * {@link #evaluate}, so a later pay-book change never changes what that work pays. A ref must be
 * of a published version (one archived since still counts); a draft, a version awaiting approval,
 * a rejected or a discarded one is refused. {@link #preview} is the exception, for Admin.
 * <p>
 * <b>Evaluation</b> is a pure function of the version's content and the facts, plus one fact this
 * service looks up: whether the work starts on a public holiday, from the market's business
 * calendar ({@link BusinessCalendarService}, P0.13). See the package documentation for the order.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/PRNUM, open question 5): work is
 * treated as holiday work when the local date of its start, in the service location's zone, is a
 * public holiday of the market; the whole job then gets the multiplier. Whether a shift that
 * crosses midnight into or out of a holiday is split by hour depends on the employment model
 * (decision D1).
 * <p>
 * <b>Market scope.</b> Works in the caller's {@link MarketScope} and never enters one. Every
 * method throws {@link com.homeservice.api.shared.market.MarketScopeRequiredException} without a
 * current market.
 */
@Service
public class PayRuleService {

	private final ConfigVersions versions;

	private final ConfigType payBookType;

	private final CurrencyDefinitions currencies;

	private final BusinessCalendarService calendars;

	PayRuleService(ConfigVersions versions, @Qualifier(PayBookConfig.BEAN) ConfigType payBookType,
			CurrencyDefinitions currencies, BusinessCalendarService calendars) {
		this.versions = versions;
		this.payBookType = payBookType;
		this.currencies = currencies;
		this.calendars = calendars;
	}

	/**
	 * The version of a pay book in force at {@code at} in the current market, for new work, or
	 * empty if none is: then the work has no pay rules, and nothing may assume a rate.
	 * @param payBookKey the pay book, for example {@code standard}
	 */
	@Transactional(readOnly = true)
	public Optional<PayBookVersion> activeAt(String payBookKey, Instant at) {
		Objects.requireNonNull(payBookKey, "payBookKey");
		Objects.requireNonNull(at, "at");
		MarketScope.require();
		return this.versions.activeAt(this.payBookType, payBookKey, at).map(PayRuleService::version);
	}

	/**
	 * What an assignment pays under the pay-book version it stored. Evaluating the same ref and
	 * facts again always gives the same result, whatever has been published since.
	 * @param payBook a published (or since archived) {@code ledger.pay-book} version
	 * @throws ConfigVersionNotFoundException if the version does not exist in the current market or
	 * is not a pay book
	 * @throws IllegalArgumentException if the version was never published, or the pay book pays a
	 * commission and the facts have no commissionable amount
	 * @throws NoApplicablePayRuleException if no base rule, or for a late cancellation no share,
	 * matches the assignment
	 * @throws com.homeservice.api.shared.money.CurrencyMismatchException if the commissionable
	 * amount is not in the pay book's currency
	 */
	@Transactional(readOnly = true)
	public PayResult evaluate(ConfigVersionRef payBook, PayFacts facts) {
		Objects.requireNonNull(payBook, "payBook");
		Objects.requireNonNull(facts, "facts");
		MarketScope.require();
		ConfigVersion version = this.versions.get(this.payBookType, payBook);
		if (version.status() != Status.PUBLISHED && version.status() != Status.ARCHIVED) {
			throw new IllegalArgumentException(
					"Pay book " + payBook + " is " + version.status() + ": only a published version can be evaluated");
		}
		return evaluate(version, facts, false);
	}

	/**
	 * Admin's pay preview: what an assignment would pay under any version of a pay book, a draft
	 * included, so a maker and a checker can see the effect of a change before it is published.
	 * The result is marked {@link PayResult#preview() preview} and is never recorded as an
	 * earning. Admin's HTTP endpoint for it waits for staff roles (P0.12).
	 * @param versionId the version's ID
	 * @throws ConfigVersionNotFoundException if there is no pay-book version with this ID in the
	 * current market
	 */
	@Transactional(readOnly = true)
	public PayResult preview(UUID versionId, PayFacts facts) {
		Objects.requireNonNull(versionId, "versionId");
		Objects.requireNonNull(facts, "facts");
		MarketScope.require();
		ConfigVersion version = this.versions.find(this.payBookType, versionId)
			.orElseThrow(() -> new ConfigVersionNotFoundException("No pay-book version " + versionId));
		return evaluate(version, facts, true);
	}

	private PayResult evaluate(ConfigVersion version, PayFacts facts, boolean preview) {
		String label = version.ref().toString();
		if (version.schemaVersion() != PayBookContent.SCHEMA_VERSION) {
			throw new InvalidPayBookException(label,
					List.of("schema version " + version.schemaVersion() + " is not supported"));
		}
		PayBook book = PayBookContent.read(version.content(), this.currencies, label);
		LocalDate localStart = facts.start().atZone(facts.zone()).toLocalDate();
		boolean holiday = this.calendars.calendar().isHoliday(localStart);
		return PayCalculator.evaluate(book, version(version), facts, holiday, this.currencies.require(book.currency()),
				preview);
	}

	private static PayBookVersion version(ConfigVersion version) {
		return new PayBookVersion(version.ref(), version.content().hash());
	}

}
