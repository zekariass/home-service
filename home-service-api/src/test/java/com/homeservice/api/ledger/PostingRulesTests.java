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
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.Transition;

/**
 * The posting rules: which accounts each business event debits and credits, and that each
 * earning transition moves exactly the earning's net pay from the account of its old state to
 * the account of its new one.
 */
class PostingRulesTests {

	private static final UUID PROVIDER = UuidV7.next();

	@Test
	void aPaymentIsReceivedIntoCustomerReceiptsAndCreditedToRevenue() {
		LedgerReference payment = LedgerReference.of("billing.payment", UuidV7.next());

		Posting posting = PostingRules.paymentReceived(payment, etb("1250.00"));

		assertThat(posting.rule()).isEqualTo("payment-received");
		assertThat(posting.sourceKey()).isEqualTo("payment-received:billing.payment:" + payment.id());
		assertThat(posting.reference()).isEqualTo(payment);
		assertThat(posting.lines()).containsExactly(PostingLine.debit(platform(CUSTOMER_RECEIPTS), etb("1250.00")),
				PostingLine.credit(platform(PLATFORM_REVENUE), etb("1250.00")));
	}

	@Test
	void gatewayFeesRefundsAndTipsUseTheirAccounts() {
		LedgerReference charge = LedgerReference.of("billing.payment", UuidV7.next());
		LedgerReference refund = LedgerReference.of("billing.refund", UuidV7.next());
		LedgerReference tip = LedgerReference.of("billing.payment", UuidV7.next());

		assertThat(PostingRules.gatewayFeeCharged(charge, etb("18.75")).lines()).containsExactly(
				PostingLine.debit(platform(GATEWAY_FEES), etb("18.75")),
				PostingLine.credit(platform(CUSTOMER_RECEIPTS), etb("18.75")));
		assertThat(PostingRules.refundIssued(refund, etb("300.00")).lines()).containsExactly(
				PostingLine.debit(platform(REFUNDS), etb("300.00")),
				PostingLine.credit(platform(CUSTOMER_RECEIPTS), etb("300.00")));
		assertThat(PostingRules.tipReceived(tip, PROVIDER, etb("50.00")).lines()).containsExactly(
				PostingLine.debit(platform(CUSTOMER_RECEIPTS), etb("50.00")),
				PostingLine.credit(provider(TIPS_PAYABLE), etb("50.00")));
		assertThat(PostingRules.tipReceived(tip, PROVIDER, etb("50.00")).sourceKey())
			.isEqualTo("tip-received:billing.payment:" + tip.id());
	}

	@Test
	void anEarningAccruesItsNetPayToThePendingPayableAndTheWithheldTaxToTaxesWithheld() {
		EarningView earning = earning(EarningStatus.PENDING, "1000.00", "20.00");

		Posting posting = PostingRules.earningAccrued(earning);

		assertThat(posting.rule()).isEqualTo("earning-accrued");
		assertThat(posting.earningId()).isEqualTo(earning.id());
		assertThat(posting.sourceKey()).isEqualTo("earning-accrued:ledger.earning:" + earning.id());
		assertThat(posting.lines()).containsExactly(PostingLine.debit(platform(PLATFORM_REVENUE), etb("1000.00")),
				PostingLine.credit(provider(PROVIDER_PAYABLES_PENDING), etb("980.00")),
				PostingLine.credit(platform(TAXES_WITHHELD), etb("20.00")));
	}

	@Test
	void anEarningWithoutWithholdingHasNoTaxLine() {
		Posting posting = PostingRules.earningAccrued(earning(EarningStatus.PENDING, "1000.00", "0"));

		assertThat(posting.lines()).containsExactly(PostingLine.debit(platform(PLATFORM_REVENUE), etb("1000.00")),
				PostingLine.credit(provider(PROVIDER_PAYABLES_PENDING), etb("1000.00")));
	}

	/**
	 * Every row of the earning transition table has a posting rule, and that rule moves the net
	 * pay out of the account of the row's from state and into the account of its to state (out of
	 * the provider's payables for PAID and REVERSED).
	 */
	@TestFactory
	Stream<DynamicTest> everyEarningTransitionMovesTheNetPayBetweenTheStatesAccounts() {
		return EarningTransitions.TABLE.transitions().stream().map(row -> DynamicTest.dynamicTest(label(row), () -> {
			EarningView earning = earning(row.from(), "1000.00", "20.00");

			Posting posting = PostingRules.earningTransition(earning, row.from(), row.event(), 3);

			Map<LedgerAccount, Money> change = debitsMinusCredits(posting.lines());
			assertThat(change.get(payableOf(row.from()))).as("change of the %s payable", row.from())
				.isEqualTo(etb("980.00"));
			if (row.to() == EarningStatus.AVAILABLE || row.to() == EarningStatus.IN_PAYOUT) {
				assertThat(change.get(payableOf(row.to()))).as("change of the %s payable", row.to())
					.isEqualTo(etb("-980.00"));
			}
			assertThat(posting.earningId()).isEqualTo(earning.id());
			assertThat(posting.sourceKey()).endsWith(":ledger.earning:" + earning.id() + ":3");
		}));
	}

	@Test
	void payingAnEarningPaysTheNetPayOutOfCustomerReceipts() {
		EarningView earning = earning(EarningStatus.IN_PAYOUT, "1000.00", "20.00");

		Posting posting = PostingRules.earningTransition(earning, EarningStatus.IN_PAYOUT, EarningEvent.CONFIRM_PAID, 4);

		assertThat(posting.rule()).isEqualTo("earning-paid");
		assertThat(posting.lines()).containsExactly(
				PostingLine.debit(provider(PROVIDER_PAYABLES_IN_PAYOUT), etb("980.00")),
				PostingLine.credit(platform(CUSTOMER_RECEIPTS), etb("980.00")));
	}

	@Test
	void reversingAnEarningUndoesItsAccrual() {
		EarningView earning = earning(EarningStatus.AVAILABLE, "1000.00", "20.00");
		Posting accrual = PostingRules.earningAccrued(earning);
		Posting release = PostingRules.earningTransition(earning, EarningStatus.PENDING, EarningEvent.RELEASE, 1);

		Posting reversal = PostingRules.earningTransition(earning, EarningStatus.AVAILABLE, EarningEvent.REVERSE, 2);

		assertThat(reversal.rule()).isEqualTo("earning-reversed");
		assertThat(reversal.lines()).containsExactly(
				PostingLine.debit(provider(PROVIDER_PAYABLES_AVAILABLE), etb("980.00")),
				PostingLine.debit(platform(TAXES_WITHHELD), etb("20.00")),
				PostingLine.credit(platform(PLATFORM_REVENUE), etb("1000.00")));
		Map<LedgerAccount, Money> net = debitsMinusCredits(
				Stream.of(accrual, release, reversal).flatMap(posting -> posting.lines().stream()).toList());
		assertThat(net.values()).allSatisfy(amount -> assertThat(amount.isZero()).isTrue());
	}

	@Test
	void eventsWithoutATableRowHaveNoPostingRule() {
		EarningView earning = earning(EarningStatus.PAID, "1000.00", "0");

		assertThatIllegalStateException()
			.isThrownBy(() -> PostingRules.earningTransition(earning, EarningStatus.PAID, EarningEvent.REVERSE, 5))
			.withMessage("No posting rule for earning event REVERSE in state PAID");
		assertThatIllegalStateException().isThrownBy(
				() -> PostingRules.earningTransition(earning, EarningStatus.AVAILABLE, EarningEvent.RELEASE, 5));
	}

	@Test
	void eachTransitionOfAnEarningHasItsOwnSourceKey() {
		EarningView earning = earning(EarningStatus.AVAILABLE, "1000.00", "0");

		Posting first = PostingRules.earningTransition(earning, EarningStatus.AVAILABLE, EarningEvent.ADD_TO_PAYOUT, 2);
		Posting second = PostingRules.earningTransition(earning, EarningStatus.AVAILABLE, EarningEvent.ADD_TO_PAYOUT, 4);

		assertThat(first.sourceKey()).isNotEqualTo(second.sourceKey());
	}

	@Test
	void aReversalPutsEveryLineOfTheOriginalOnTheOtherSide() {
		UUID originalId = UuidV7.next();
		LedgerTransactionView original = new LedgerTransactionView(originalId, "refund-issued:billing.refund:x",
				"refund-issued", LedgerReference.of("billing.refund", UuidV7.next()), "ETB", null, null,
				Actor.system("test"), null, null, Instant.parse("2026-12-20T10:00:00Z"),
				List.of(new LedgerEntryView(originalId, 1, platform(REFUNDS), EntrySide.DEBIT, etb("300.00")),
						new LedgerEntryView(originalId, 2, platform(CUSTOMER_RECEIPTS), EntrySide.CREDIT,
								etb("300.00"))));

		Posting reversal = PostingRules.reversalOf(original);

		assertThat(reversal.rule()).isEqualTo("reversal");
		assertThat(reversal.reversesTransactionId()).isEqualTo(originalId);
		assertThat(reversal.reference()).isEqualTo(LedgerReference.of("ledger.transaction", originalId));
		assertThat(reversal.sourceKey()).isEqualTo("reversal:ledger.transaction:" + originalId);
		assertThat(reversal.lines()).containsExactly(PostingLine.credit(platform(REFUNDS), etb("300.00")),
				PostingLine.debit(platform(CUSTOMER_RECEIPTS), etb("300.00")));
	}

	static EarningView earning(EarningStatus status, String gross, String withheld) {
		Money grossPay = etb(gross);
		Money withheldTax = etb(withheld);
		Instant at = Instant.parse("2026-12-20T10:00:00Z");
		return new EarningView(UuidV7.next(), "test:" + UuidV7.next(), PROVIDER,
				LedgerReference.of("scheduling.occurrence", UuidV7.next()), "pay-rule-v1", status, grossPay, withheldTax,
				grossPay.minus(withheldTax), at, at, 1, at, at);
	}

	private static LedgerAccount payableOf(EarningStatus status) {
		return switch (status) {
			case PENDING -> provider(PROVIDER_PAYABLES_PENDING);
			case AVAILABLE -> provider(PROVIDER_PAYABLES_AVAILABLE);
			case IN_PAYOUT -> provider(PROVIDER_PAYABLES_IN_PAYOUT);
			default -> throw new IllegalArgumentException("No payable account for " + status);
		};
	}

	private static Map<LedgerAccount, Money> debitsMinusCredits(List<PostingLine> lines) {
		Map<LedgerAccount, Money> change = new HashMap<>();
		for (PostingLine line : lines) {
			Money signed = (line.side() == EntrySide.DEBIT) ? line.amount() : line.amount().negate();
			change.merge(line.account(), signed, Money::plus);
		}
		return change;
	}

	private static String label(Transition<EarningStatus, EarningEvent, EarningContext> row) {
		return row.from() + " --" + row.event() + "--> " + row.to();
	}

	private static LedgerAccount platform(LedgerAccountType type) {
		return LedgerAccount.platform(type, "ETB");
	}

	private static LedgerAccount provider(LedgerAccountType type) {
		return LedgerAccount.provider(type, PROVIDER, "ETB");
	}

	private static Money etb(String amount) {
		return Money.of(amount, "ETB");
	}

}
