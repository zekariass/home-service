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
 * one occurrence of an assignment pays under it. The assignment, fulfilment and ledger modules
 * call it: assignment to show pay up front on a job offer, ledger (P1.F1) to record the earning of
 * completed or late-cancelled work.
 * <p>
 * <b>Versions.</b> New work takes the version in force with {@link #activeAt} and stores the
 * {@link PayBookVersion} (ref and content hash). Everything after that evaluates the stored
 * version with {@link #evaluate(PayBookVersion, PayFacts)}, so a later pay-book change never
 * changes which rules that work is paid by. Only a version that is, was or will be in force can
 * be evaluated: one that {@code activeAt} returns at its own effective time. A draft, a version
 * awaiting approval, a rejected or discarded one, a scheduled one cancelled before it took effect,
 * and one replaced by a later version published for the same effective time are refused with
 * {@link PayBookVersionNotUsableException}. {@link #preview} is the exception, for Admin.
 * <p>
 * <b>What is fixed and what is not.</b> The rules come from the stored version and never change.
 * Whether the work is on a public holiday is <em>not</em> part of the version: it is looked up in
 * the market's business calendar ({@link BusinessCalendarService}, P0.13) at every evaluation,
 * from the local date of the start in the service location's zone. An announced holiday entered
 * after an offer was shown, or a holiday deactivated, therefore changes the pay of a later
 * evaluation. The result records the date and the answer used ({@link PayResult#workDate()},
 * {@link PayResult#holiday()}).
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/28, open question 8): whether pay
 * shown up front (Design §7.5) is a promise. If it is, the caller stores the result's holiday
 * answer with the offer and the pay is not re-evaluated against a later calendar; and a pay book
 * cancelled before it took effect would have to be honoured instead of refused, as it is today.
 * The owner also decides which time new work takes its version for ({@link #activeAt}).
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/28, open question 5): work is
 * treated as holiday work when the local date of its start, in the service location's zone, is a
 * public holiday of the market; the whole job then gets the multiplier. Whether a shift that
 * crosses midnight into or out of a holiday is split by hour depends on the employment model
 * (decision D1).
 * <p>
 * <b>Market scope.</b> Works in the caller's {@link MarketScope} and never enters one. Every
 * method throws {@link com.homeservice.api.shared.market.MarketScopeRequiredException} without a
 * current market. {@link #evaluate} and {@link #preview} also refuse, with
 * {@link MarketCurrencyUnavailableException}, when the market's currency cannot be confirmed
 * because the market is not active ({@link MarketCurrency}): pay is never evaluated without
 * checking that the pay book pays in the market's currency.
 */
@Service
public class PayRuleService {

	private final ConfigVersions versions;

	private final ConfigType payBookType;

	private final CurrencyDefinitions currencies;

	private final MarketCurrency marketCurrency;

	private final BusinessCalendarService calendars;

	private final PayRulesProperties properties;

	PayRuleService(ConfigVersions versions, @Qualifier(PayBookConfig.BEAN) ConfigType payBookType,
			CurrencyDefinitions currencies, MarketCurrency marketCurrency, BusinessCalendarService calendars,
			PayRulesProperties properties) {
		this.versions = versions;
		this.payBookType = payBookType;
		this.currencies = currencies;
		this.marketCurrency = marketCurrency;
		this.calendars = calendars;
		this.properties = properties;
	}

	/**
	 * The version of a pay book in force at {@code at} in the current market, for new work, or
	 * empty if none is: then the work has no pay rules, and nothing may assume a rate. A version
	 * published to take effect after {@code at} is not returned, and one archived after {@code at}
	 * still is.
	 * @param payBookKey the pay book, for example {@code standard}
	 * @param at the point in time whose version is wanted. The caller decides which: the time the
	 * offer is made (pay as shown when the provider accepted) or the work's start (pay as in force
	 * when the work is done). That choice is the owner's (open question 8).
	 */
	@Transactional(readOnly = true)
	public Optional<PayBookVersion> activeAt(String payBookKey, Instant at) {
		Objects.requireNonNull(payBookKey, "payBookKey");
		Objects.requireNonNull(at, "at");
		MarketScope.require();
		return this.versions.activeAt(this.payBookType, payBookKey, at).map(PayRuleService::version);
	}

	/**
	 * What an occurrence pays under the pay-book version its work stored, after checking that the
	 * version's content is still the content that was stored (its hash). Prefer this to
	 * {@link #evaluate(ConfigVersionRef, PayFacts)} when the hash was stored.
	 * @throws InvalidPayBookException if the version's content hash is not the stored one
	 * @see #evaluate(ConfigVersionRef, PayFacts)
	 */
	@Transactional(readOnly = true)
	public PayResult evaluate(PayBookVersion payBook, PayFacts facts) {
		Objects.requireNonNull(payBook, "payBook");
		Objects.requireNonNull(facts, "facts");
		String currency = requireMarketCurrency();
		ConfigVersion version = usable(payBook.ref());
		if (!version.content().hash().equals(payBook.contentHash())) {
			throw new InvalidPayBookException(payBook.ref().toString(),
					List.of("its content hash is not the one stored with the work"));
		}
		return evaluate(version, currency, facts, false);
	}

	/**
	 * What an occurrence pays under the pay-book version its work stored. The rules are those of
	 * that version, whatever has been published since; the holiday answer comes from the market's
	 * calendar at the time of the call (see the class documentation).
	 * @param payBook a {@code ledger.pay-book} version that is or was in force
	 * @throws ConfigVersionNotFoundException if the version does not exist in the current market or
	 * is not a pay book
	 * @throws PayBookVersionNotUsableException if the version is not, was not and will not be in
	 * force
	 * @throws MarketCurrencyUnavailableException if the current market is not active, so its
	 * currency cannot be confirmed
	 * @throws InvalidPayBookException if the version cannot be evaluated, for example because its
	 * currency is not the market's
	 * @throws IllegalArgumentException if the pay book pays a commission and the facts have no
	 * commissionable amount
	 * @throws WorkPeriodTooLongException if the period is longer than
	 * {@code homeservice.pay-rules.max-work-period}
	 * @throws NoApplicablePayRuleException if no base rule, or for a late cancellation no share,
	 * matches the assignment
	 * @throws com.homeservice.api.shared.money.CurrencyMismatchException if a commission applies and
	 * the commissionable amount is not in the pay book's currency
	 */
	@Transactional(readOnly = true)
	public PayResult evaluate(ConfigVersionRef payBook, PayFacts facts) {
		Objects.requireNonNull(payBook, "payBook");
		Objects.requireNonNull(facts, "facts");
		String currency = requireMarketCurrency();
		return evaluate(usable(payBook), currency, facts, false);
	}

	/**
	 * Admin's pay preview: what an occurrence would pay under any version of a pay book, a draft
	 * included, so a maker and a checker can see the effect of a change before it is published.
	 * The result is marked {@link PayResult#preview() preview}: it has no earning key and is never
	 * recorded as an earning. Admin's HTTP endpoint for it waits for staff roles (P0.12).
	 * @param versionId the version's ID
	 * @throws ConfigVersionNotFoundException if there is no pay-book version with this ID in the
	 * current market
	 * @throws MarketCurrencyUnavailableException if the current market is not active, so its
	 * currency cannot be confirmed
	 */
	@Transactional(readOnly = true)
	public PayResult preview(UUID versionId, PayFacts facts) {
		Objects.requireNonNull(versionId, "versionId");
		Objects.requireNonNull(facts, "facts");
		String currency = requireMarketCurrency();
		ConfigVersion version = this.versions.find(this.payBookType, versionId)
			.orElseThrow(() -> new ConfigVersionNotFoundException("No pay-book version " + versionId));
		return evaluate(version, currency, facts, true);
	}

	/**
	 * The version a ref names, if it is, was or will be in force: published or archived, and the
	 * version {@code activeAt} returns at its own effective time. That one rule refuses a scheduled
	 * version cancelled before it took effect (its closing time is not after its effective time),
	 * and one that a later version published for the same effective time replaced before it took
	 * effect (on a tie the higher number is in force), while a version superseded after it was in
	 * force still pays the work done under it.
	 */
	private ConfigVersion usable(ConfigVersionRef ref) {
		ConfigVersion version = this.versions.get(this.payBookType, ref);
		if (version.status() != Status.PUBLISHED && version.status() != Status.ARCHIVED) {
			throw new PayBookVersionNotUsableException(
					"Pay book " + ref + " is " + version.status() + ": only a published version can be evaluated");
		}
		Instant effectiveFrom = version.effectiveFrom();
		boolean inForceAtItsEffectiveTime = effectiveFrom != null
				&& this.versions.activeAt(this.payBookType, ref.key(), effectiveFrom)
					.map(ConfigVersion::id)
					.filter(version.id()::equals)
					.isPresent();
		if (!inForceAtItsEffectiveTime) {
			throw new PayBookVersionNotUsableException(
					"Pay book " + ref + " was never in force: it was cancelled or replaced before it took effect");
		}
		return version;
	}

	/**
	 * The current market's currency, checked before anything else so that nothing is evaluated
	 * in a market whose currency cannot be confirmed.
	 */
	private String requireMarketCurrency() {
		String currency = this.marketCurrency.current();
		if (currency == null) {
			throw new MarketCurrencyUnavailableException("The current market is not active, so its currency cannot "
					+ "be confirmed and no pay is evaluated in it");
		}
		return currency;
	}

	private PayResult evaluate(ConfigVersion version, String marketCurrencyCode, PayFacts facts, boolean preview) {
		String label = version.ref().toString();
		if (version.schemaVersion() != PayBookContent.SCHEMA_VERSION) {
			throw new InvalidPayBookException(label,
					List.of("schema version " + version.schemaVersion() + " is not supported"));
		}
		PayBook book = PayBookContent.read(version.content(), this.currencies, marketCurrencyCode, label);
		LocalDate localStart = facts.start().atZone(facts.zone()).toLocalDate();
		// Only the year's holidays, not the whole business calendar (business hours are not needed).
		boolean holiday = this.calendars.publicHolidaysIn(localStart.getYear()).containsKey(localStart);
		return PayCalculator.evaluate(book, version(version), facts, holiday, this.currencies.require(book.currency()),
				this.properties.getMaxWorkPeriod(), preview);
	}

	private static PayBookVersion version(ConfigVersion version) {
		return new PayBookVersion(version.ref(), version.content().hash());
	}

}
