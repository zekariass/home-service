package com.homeservice.api.scheduling.policy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;

/**
 * The policy module's published API: which policy version is in force, and what it decides
 * (Design §5.1, §10.7). The scheduling, booking, billing and fulfilment modules call it.
 * <p>
 * <b>Versions.</b> New work (an offer, a new agreement) takes the version in force with
 * {@link #activeAt} and stores its {@link PolicyVersion#ref() ref}. Everything after that
 * evaluates the stored ref, so a later policy change never changes what an agreement agreed. A
 * ref must be of a version that was published; a draft, a version awaiting approval, and a
 * rejected or discarded one are refused. An archived version is accepted, because agreements
 * made under it keep it. That includes a version archived while it was still scheduled, which
 * never took effect: {@link #activeAt} never returns one, so only a ref stored by other means
 * can name it. Whether such a ref may still be evaluated is for P0.25 to decide (it can compare
 * the agreement's time with the version's effective time).
 * <p>
 * <b>Evaluate once, then store the quote.</b> Every evaluation uses the current time from the
 * clock, so the same question asked later can get another answer (a tier boundary passes, a trial
 * ends). A caller therefore evaluates once, in the transaction of the request it answers (the
 * customer's cancellation, the change request), and stores the quote with the policy version ref
 * on that record (P0.25). Retries, event listeners and billing use the stored quote and never
 * evaluate again. OPEN-QUESTION (https://github.com/zekariass/home-service/pull/27, O9): whether
 * operations may evaluate at the time the customer asked (for example a request made by phone
 * and entered later) is for the owner; it is not built.
 * <p>
 * <b>Evaluation</b> is a pure function of the version's content, the arguments and the current
 * time from the injected {@link Clock}. Each result records the version and content hash it used,
 * and the time it was evaluated for.
 * <p>
 * <b>Money.</b> Prices are {@link Money} in the policy's currency (a different one throws
 * {@link com.homeservice.api.shared.money.CurrencyMismatchException}), aligned to its decimal
 * places. The price is the occurrence's agreed amount; until the pricing engine's price snapshots
 * exist (P0.23) the caller passes the amount. Fees are rounded with the policy's own rounding
 * rule, never past the price a percentage is taken from, and returned at the currency's
 * precision. OPEN-QUESTION (https://github.com/zekariass/home-service/pull/27, O4): which amount
 * is "the agreed amount" a percentage applies to (list price, discounted price, or what was paid
 * after promotions and credits, Design §6.8, §10.9) is not decided; it is tied to P0.23's price
 * snapshot.
 * <p>
 * <b>Market scope.</b> Works in the caller's {@link MarketScope} and never enters one. Every
 * method throws {@link com.homeservice.api.shared.market.MarketScopeRequiredException} without a
 * current market.
 */
@Service
public class PolicyService {

	private final ConfigVersions versions;

	private final PolicyTypes types;

	private final CurrencyDefinitions currencies;

	private final Clock clock;

	PolicyService(ConfigVersions versions, PolicyTypes types, CurrencyDefinitions currencies, Clock clock) {
		this.versions = versions;
		this.types = types;
		this.currencies = currencies;
		this.clock = clock;
	}

	/**
	 * The version of a policy in force at {@code at} in the current market, for new work, or
	 * empty if none is: then the policy is not configured, and nothing may assume one.
	 * @param policyKey the configured thing, for example the service variant's code
	 */
	public Optional<PolicyVersion> activeAt(PolicyKind kind, String policyKey, Instant at) {
		MarketScope.require();
		return this.versions.activeAt(this.types.of(kind), policyKey, at).map(PolicyService::version);
	}

	/**
	 * What cancelling an occurrence now costs: "what does cancelling this occurrence now cost?".
	 * See {@link PolicyKind#CANCELLATION} for the rules, including the boundary: a notice of
	 * exactly a tier's {@code minNotice} gets that tier.
	 * @param policy a {@link PolicyKind#CANCELLATION} version
	 * @param occurrenceStart when the occurrence starts
	 * @param occurrencePrice the occurrence's agreed price, not negative
	 * @throws com.homeservice.api.administration.versioning.ConfigVersionNotFoundException if the
	 * version does not exist in the current market or is of another kind
	 */
	public NoticeChargeQuote cancellation(ConfigVersionRef policy, Instant occurrenceStart, Money occurrencePrice) {
		return noticeCharge(PolicyKind.CANCELLATION, policy, occurrenceStart, occurrencePrice);
	}

	/**
	 * What rescheduling an occurrence now costs, with the same rules as {@link #cancellation}.
	 * @param policy a {@link PolicyKind#RESCHEDULING} version
	 */
	public NoticeChargeQuote rescheduling(ConfigVersionRef policy, Instant occurrenceStart, Money occurrencePrice) {
		return noticeCharge(PolicyKind.RESCHEDULING, policy, occurrenceStart, occurrencePrice);
	}

	/**
	 * What is refunded in one case.
	 * @param policy a {@link PolicyKind#REFUND} version
	 */
	public RefundQuote refund(ConfigVersionRef policy, RefundCase refundCase, RefundBasis basis) {
		Objects.requireNonNull(refundCase, "refundCase");
		Objects.requireNonNull(basis, "basis");
		ConfigVersion version = load(PolicyKind.REFUND, policy);
		RefundPolicy refund = PolicyContent.refund(version.content(), label(version));
		return refund.evaluate(version(version), refundCase, basis, this.clock.instant(),
				currency(refund.money().currency()));
	}

	/**
	 * Whether an extension of an occurrence is allowed (Design §6.6).
	 * @param policy an {@link PolicyKind#OVERTIME} version
	 * @param alreadyApproved the extensions already approved for the occurrence
	 * @param requested the extension asked for
	 */
	public ExtensionDecision extension(ConfigVersionRef policy, Duration alreadyApproved, Duration requested) {
		Objects.requireNonNull(alreadyApproved, "alreadyApproved");
		Objects.requireNonNull(requested, "requested");
		ConfigVersion version = load(PolicyKind.OVERTIME, policy);
		return PolicyContent.overtime(version.content(), label(version))
			.evaluate(version(version), alreadyApproved, requested, this.clock.instant());
	}

	/**
	 * What a replacement the customer asks for now costs (Design §4.2): free within the trial,
	 * otherwise the policy's {@code afterTrial} charge on the monthly fee.
	 * @param policy a {@link PolicyKind#REPLACEMENT} version
	 * @param placementStart when the placement started
	 * @param zone the IANA time zone of the service location, for the trial's calendar days
	 * @param monthlyFee the placement's agreed monthly fee, not negative
	 */
	public ReplacementQuote customerReplacement(ConfigVersionRef policy, Instant placementStart, ZoneId zone,
			Money monthlyFee) {
		Objects.requireNonNull(placementStart, "placementStart");
		Objects.requireNonNull(zone, "zone");
		Objects.requireNonNull(monthlyFee, "monthlyFee");
		ConfigVersion version = load(PolicyKind.REPLACEMENT, policy);
		ReplacementPolicy replacement = PolicyContent.replacement(version.content(), label(version));
		return replacement.evaluateCustomerRequest(version(version), placementStart, zone, this.clock.instant(),
				monthlyFee, currency(replacement.money().currency()));
	}

	/**
	 * By when operations must have found a replacement for cover that ended at
	 * {@code coverEndedAt} (the replacement guarantee, Design §4.2).
	 * @param policy a {@link PolicyKind#REPLACEMENT} version
	 */
	public ReplacementDeadline replacementDeadline(ConfigVersionRef policy, Instant coverEndedAt) {
		Objects.requireNonNull(coverEndedAt, "coverEndedAt");
		ConfigVersion version = load(PolicyKind.REPLACEMENT, policy);
		return PolicyContent.replacement(version.content(), label(version)).deadline(version(version), coverEndedAt);
	}

	private NoticeChargeQuote noticeCharge(PolicyKind kind, ConfigVersionRef policy, Instant occurrenceStart,
			Money occurrencePrice) {
		Objects.requireNonNull(occurrenceStart, "occurrenceStart");
		Objects.requireNonNull(occurrencePrice, "occurrencePrice");
		ConfigVersion version = load(kind, policy);
		NoticeChargePolicy notice = PolicyContent.noticeCharge(version.content(), label(version));
		return notice.evaluate(version(version), occurrenceStart, this.clock.instant(), occurrencePrice,
				currency(notice.money().currency()));
	}

	/** The version a ref names, if it is of this kind and was published. */
	private ConfigVersion load(PolicyKind kind, ConfigVersionRef ref) {
		Objects.requireNonNull(ref, "policy");
		MarketScope.require();
		ConfigVersion version = this.versions.get(this.types.of(kind), ref);
		if (version.status() != Status.PUBLISHED && version.status() != Status.ARCHIVED) {
			throw new IllegalArgumentException(
					"Policy " + ref + " is " + version.status() + ": only a published version can be evaluated");
		}
		if (version.schemaVersion() != PolicyContent.SCHEMA_VERSION) {
			throw new InvalidPolicyException(ref.toString(),
					List.of("schema version " + version.schemaVersion() + " is not supported"));
		}
		return version;
	}

	private CurrencyDefinition currency(String code) {
		return this.currencies.require(code);
	}

	private static PolicyVersion version(ConfigVersion version) {
		return new PolicyVersion(version.ref(), version.content().hash());
	}

	private static String label(ConfigVersion version) {
		return version.ref().toString();
	}

}
