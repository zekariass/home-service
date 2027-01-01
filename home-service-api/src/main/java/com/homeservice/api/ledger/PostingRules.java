package com.homeservice.api.ledger;

import static com.homeservice.api.ledger.LedgerAccountType.CUSTOMER_RECEIPTS;
import static com.homeservice.api.ledger.LedgerAccountType.GATEWAY_FEES;
import static com.homeservice.api.ledger.LedgerAccountType.PLATFORM_REVENUE;
import static com.homeservice.api.ledger.LedgerAccountType.PROVIDER_PAYABLES_AVAILABLE;
import static com.homeservice.api.ledger.LedgerAccountType.PROVIDER_PAYABLES_IN_PAYOUT;
import static com.homeservice.api.ledger.LedgerAccountType.PROVIDER_PAYABLES_PENDING;
import static com.homeservice.api.ledger.LedgerAccountType.REFUNDS;
import static com.homeservice.api.ledger.LedgerAccountType.TAXES_WITHHELD;
import static com.homeservice.api.ledger.LedgerAccountType.TIPS_PAYABLE;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * The posting rules (Design §10.8): for each business event, which accounts are debited and
 * credited. Pure functions; {@link Posting} checks that each result balances. The source key of
 * each posting is {@code <rule>:<reference type>:<reference id>}, with the earning's version
 * appended for earning transitions, so the same event posted twice gives the same key.
 *
 * <pre>
 * | Rule                    | Debit                                       | Credit                                   |
 * |-------------------------|---------------------------------------------|------------------------------------------|
 * | payment-received        | CUSTOMER_RECEIPTS            amount         | PLATFORM_REVENUE             amount      |
 * | gateway-fee-charged     | GATEWAY_FEES                 fee            | CUSTOMER_RECEIPTS            fee         |
 * | refund-issued           | REFUNDS                      amount         | CUSTOMER_RECEIPTS            amount      |
 * | tip-received            | CUSTOMER_RECEIPTS            amount         | TIPS_PAYABLE (provider)      amount      |
 * | tip-paid-out            | TIPS_PAYABLE (provider)      tips           | CUSTOMER_RECEIPTS            tips        |
 * | earning-accrued         | PLATFORM_REVENUE             gross          | PROVIDER_PAYABLES_PENDING    net         |
 * |                         |                                             | TAXES_WITHHELD               withheld    |
 * | earning-released        | PROVIDER_PAYABLES_PENDING    net            | PROVIDER_PAYABLES_AVAILABLE  net         |
 * | earning-added-to-payout | PROVIDER_PAYABLES_AVAILABLE  net            | PROVIDER_PAYABLES_IN_PAYOUT  net         |
 * | earning-payout-failed   | PROVIDER_PAYABLES_IN_PAYOUT  net            | PROVIDER_PAYABLES_AVAILABLE  net         |
 * | earning-paid            | PROVIDER_PAYABLES_IN_PAYOUT  net            | CUSTOMER_RECEIPTS            net         |
 * | earning-reversed        | PROVIDER_PAYABLES_(PENDING|AVAILABLE) net   | PLATFORM_REVENUE             gross       |
 * |                         | TAXES_WITHHELD               withheld       |                                          |
 * | reversal                | every credit of the original                | every debit of the original              |
 * </pre>
 *
 * A withheld amount of zero has no line. The amounts come from the caller (billing, the pay
 * rules, gateway reports); no rule here calculates a price, fee or rate.
 * <p>
 * OPEN-QUESTION: (P0.27 pull request, open question 3) revenue recognition and the
 * principal-or-agent treatment of provider pay are not decided (D1, D6, tax advisor). These rules
 * credit a customer payment to platform revenue when it is received and debit provider pay
 * against it when it accrues, so revenue is net of provider pay. A different treatment (deferred
 * revenue until the service is delivered, provider pay as cost of service, VAT on the platform
 * fee only) changes these rules, not the ledger's mechanism.
 * <ul>
 * <li><b>VAT.</b> There is no output-tax account, and none is added before D6. Until D6 is
 * decided, VAT-inclusive customer receipts must not be posted with {@code payment-received} as it
 * is; once it is, {@code payment-received} gains an output-tax line (and the chart an account).</li>
 * <li><b>Negative revenue.</b> Debiting provider pay to revenue can make revenue negative, for
 * example when a late-cancellation share, guaranteed hours or postpaid work accrues pay before,
 * or without, a matching customer payment.</li>
 * </ul>
 * <p>
 * OPEN-QUESTION: (P0.27 pull request, open question 4) withholding is taken when the earning
 * accrues and handed back if it is reversed; whether it is instead taken at payout, and how it is
 * remitted to the tax authority, is not decided. Also open:
 * <ul>
 * <li>gateway fees on refunds and payouts;</li>
 * <li>whether tips go through a hold or withholding (tips have no states yet). Tips are paid
 * out with a provider's payout item ({@code tip-paid-out}, one posting per PAID item, as
 * {@code earning-paid} pays out of CUSTOMER_RECEIPTS);</li>
 * <li>refunding a tip: {@code refund-issued} debits REFUNDS, a contra-revenue account, although a
 * tip never was revenue, so a tip refund needs its own rule (debit TIPS_PAYABLE) once decided;</li>
 * <li>recovering pay already paid out (a paid earning cannot be reversed).</li>
 * </ul>
 */
final class PostingRules {

	/** The reference type of earnings, for the transactions of an earning's lifecycle. */
	static final String EARNING_REFERENCE_TYPE = EarningTransitions.RECORD_TYPE;

	/** The reference type of a reversed transaction. */
	static final String TRANSACTION_REFERENCE_TYPE = "ledger.transaction";

	private PostingRules() {
	}

	/** A customer payment confirmed by the gateway (Design §10.1 step 6). */
	static Posting paymentReceived(LedgerReference payment, Money amount) {
		String currency = amount.currency();
		return posting("payment-received", payment, null, List.of(
				PostingLine.debit(LedgerAccount.platform(CUSTOMER_RECEIPTS, currency), amount),
				PostingLine.credit(LedgerAccount.platform(PLATFORM_REVENUE, currency), amount)));
	}

	/** A fee the gateway charged, for example on a payment, from its settlement report. */
	static Posting gatewayFeeCharged(LedgerReference charge, Money fee) {
		String currency = fee.currency();
		return posting("gateway-fee-charged", charge, null, List.of(
				PostingLine.debit(LedgerAccount.platform(GATEWAY_FEES, currency), fee),
				PostingLine.credit(LedgerAccount.platform(CUSTOMER_RECEIPTS, currency), fee)));
	}

	/** A refund paid back to a customer (Design §10.7). */
	static Posting refundIssued(LedgerReference refund, Money amount) {
		String currency = amount.currency();
		return posting("refund-issued", refund, null, List.of(
				PostingLine.debit(LedgerAccount.platform(REFUNDS, currency), amount),
				PostingLine.credit(LedgerAccount.platform(CUSTOMER_RECEIPTS, currency), amount)));
	}

	/** A tip a customer paid for a provider. */
	static Posting tipReceived(LedgerReference tip, UUID providerId, Money amount) {
		String currency = amount.currency();
		return posting("tip-received", tip, null, List.of(
				PostingLine.debit(LedgerAccount.platform(CUSTOMER_RECEIPTS, currency), amount),
				PostingLine.credit(LedgerAccount.provider(TIPS_PAYABLE, providerId, currency), amount)));
	}

	/** The reference type of payout items, for the paying out of their tips. */
	static final String PAYOUT_ITEM_REFERENCE_TYPE = PayoutItemTransitions.RECORD_TYPE;

	/**
	 * The tips a PAID payout item paid out (ledger.yaml PAYOUT ITEM STATES: "tips paid out"): the
	 * provider's TIPS_PAYABLE falls by them, paid out of CUSTOMER_RECEIPTS like the item's earnings.
	 */
	static Posting tipPaidOut(UUID payoutItemId, UUID providerId, Money tips) {
		String currency = tips.currency();
		return posting("tip-paid-out", LedgerReference.of(PAYOUT_ITEM_REFERENCE_TYPE, payoutItemId), null, List.of(
				PostingLine.debit(LedgerAccount.provider(TIPS_PAYABLE, providerId, currency), tips),
				PostingLine.credit(LedgerAccount.platform(CUSTOMER_RECEIPTS, currency), tips)));
	}

	/** A newly recorded earning: the provider is owed its net pay, the tax authority the rest. */
	static Posting earningAccrued(EarningView earning) {
		String currency = earning.currency();
		List<PostingLine> lines = new ArrayList<>();
		lines.add(PostingLine.debit(LedgerAccount.platform(PLATFORM_REVENUE, currency), earning.gross()));
		lines.add(PostingLine.credit(LedgerAccount.provider(PROVIDER_PAYABLES_PENDING, earning.providerId(), currency),
				earning.net()));
		if (earning.withheld().isPositive()) {
			lines.add(PostingLine.credit(LedgerAccount.platform(TAXES_WITHHELD, currency), earning.withheld()));
		}
		return posting("earning-accrued", earningReference(earning), earning.id(), lines);
	}

	/**
	 * The posting for an earning's transition from {@code from} by {@code event}.
	 * @param earning the earning before the transition
	 * @param newVersion the earning's version after the transition, which makes the source key of
	 * each transition unique (an earning can enter the same state twice, for example after a
	 * failed payout)
	 * @throws IllegalStateException if the table has no such transition
	 */
	static Posting earningTransition(EarningView earning, EarningStatus from, EarningEvent event, long newVersion) {
		String currency = earning.currency();
		UUID providerId = earning.providerId();
		Money net = earning.net();
		LedgerAccount pending = LedgerAccount.provider(PROVIDER_PAYABLES_PENDING, providerId, currency);
		LedgerAccount available = LedgerAccount.provider(PROVIDER_PAYABLES_AVAILABLE, providerId, currency);
		LedgerAccount inPayout = LedgerAccount.provider(PROVIDER_PAYABLES_IN_PAYOUT, providerId, currency);
		String rule;
		List<PostingLine> lines = new ArrayList<>();
		switch (event) {
			case RELEASE -> {
				requireFrom(from, event, EarningStatus.PENDING);
				rule = "earning-released";
				lines.add(PostingLine.debit(pending, net));
				lines.add(PostingLine.credit(available, net));
			}
			case ADD_TO_PAYOUT -> {
				requireFrom(from, event, EarningStatus.AVAILABLE);
				rule = "earning-added-to-payout";
				lines.add(PostingLine.debit(available, net));
				lines.add(PostingLine.credit(inPayout, net));
			}
			case PAYOUT_FAILED -> {
				requireFrom(from, event, EarningStatus.IN_PAYOUT);
				rule = "earning-payout-failed";
				lines.add(PostingLine.debit(inPayout, net));
				lines.add(PostingLine.credit(available, net));
			}
			case CONFIRM_PAID -> {
				requireFrom(from, event, EarningStatus.IN_PAYOUT);
				rule = "earning-paid";
				lines.add(PostingLine.debit(inPayout, net));
				lines.add(PostingLine.credit(LedgerAccount.platform(CUSTOMER_RECEIPTS, currency), net));
			}
			case REVERSE -> {
				LedgerAccount holding = switch (from) {
					case PENDING -> pending;
					case AVAILABLE -> available;
					default -> throw noSuchTransition(from, event);
				};
				rule = "earning-reversed";
				lines.add(PostingLine.debit(holding, net));
				if (earning.withheld().isPositive()) {
					lines.add(PostingLine.debit(LedgerAccount.platform(TAXES_WITHHELD, currency), earning.withheld()));
				}
				lines.add(PostingLine.credit(LedgerAccount.platform(PLATFORM_REVENUE, currency), earning.gross()));
			}
			default -> throw noSuchTransition(from, event);
		}
		LedgerReference reference = earningReference(earning);
		return new Posting(rule, reference, sourceKey(rule, reference) + ":" + newVersion, currency, lines, earning.id(),
				null);
	}

	/**
	 * The correction of a transaction: the same lines on the opposite sides, so the two together
	 * leave every account as it was. The original is never changed.
	 */
	static Posting reversalOf(LedgerTransactionView original) {
		LedgerReference reference = LedgerReference.of(TRANSACTION_REFERENCE_TYPE, original.id());
		String rule = "reversal";
		List<PostingLine> lines = original.lines().stream().map(PostingLine::reversed).toList();
		return new Posting(rule, reference, sourceKey(rule, reference), original.currency(), lines, null, original.id());
	}

	private static Posting posting(String rule, LedgerReference reference, @Nullable UUID earningId,
			List<PostingLine> lines) {
		String currency = lines.getFirst().amount().currency();
		return new Posting(rule, reference, sourceKey(rule, reference), currency, lines, earningId, null);
	}

	private static String sourceKey(String rule, LedgerReference reference) {
		return rule + ":" + reference.type() + ":" + reference.id();
	}

	private static LedgerReference earningReference(EarningView earning) {
		return LedgerReference.of(EARNING_REFERENCE_TYPE, earning.id());
	}

	private static void requireFrom(EarningStatus from, EarningEvent event, EarningStatus expected) {
		if (from != expected) {
			throw noSuchTransition(from, event);
		}
	}

	private static IllegalStateException noSuchTransition(EarningStatus from, EarningEvent event) {
		return new IllegalStateException("No posting rule for earning event " + event + " in state " + from);
	}

}
