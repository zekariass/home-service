package com.homeservice.api.ledger;

import static com.homeservice.api.ledger.LedgerAccountType.CUSTOMER_RECEIPTS;
import static com.homeservice.api.ledger.LedgerAccountType.PLATFORM_REVENUE;
import static com.homeservice.api.ledger.LedgerAccountType.PROVIDER_PAYABLES_PENDING;
import static com.homeservice.api.ledger.LedgerAccountType.TAXES_WITHHELD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * The double-entry rules every posting obeys before anything reaches the database: it balances,
 * has at least two lines, uses one currency and only positive amounts.
 */
class PostingTests {

	private static final LedgerReference PAYMENT = LedgerReference.of("billing.payment", UuidV7.next());

	private static final LedgerAccount RECEIPTS_ETB = LedgerAccount.platform(CUSTOMER_RECEIPTS, "ETB");

	private static final LedgerAccount REVENUE_ETB = LedgerAccount.platform(PLATFORM_REVENUE, "ETB");

	@Test
	void aBalancedPostingIsAccepted() {
		UUID provider = UuidV7.next();
		Posting posting = posting(List.of(PostingLine.debit(REVENUE_ETB, etb("1000.00")),
				PostingLine.credit(LedgerAccount.provider(PROVIDER_PAYABLES_PENDING, provider, "ETB"), etb("980.00")),
				PostingLine.credit(LedgerAccount.platform(TAXES_WITHHELD, "ETB"), etb("20.00"))));

		assertThat(posting.total()).isEqualTo(etb("1000"));
		assertThat(posting.lines()).hasSize(3);
	}

	@Test
	void aPostingThatDoesNotBalanceIsRefused() {
		assertThatExceptionOfType(InvalidPostingException.class)
			.isThrownBy(() -> posting(List.of(PostingLine.debit(RECEIPTS_ETB, etb("1000.00")),
					PostingLine.credit(REVENUE_ETB, etb("999.99")))))
			.withMessage("A posting must balance: the debits and credits of payment-received differ");
	}

	@Test
	void aPostingNeedsAtLeastTwoLines() {
		assertThatExceptionOfType(InvalidPostingException.class)
			.isThrownBy(() -> posting(List.of(PostingLine.debit(RECEIPTS_ETB, etb("10.00")))))
			.withMessage("A posting needs at least two lines, but payment-received has 1");
		assertThatExceptionOfType(InvalidPostingException.class).isThrownBy(() -> posting(List.of()));
	}

	@Test
	void aPostingCannotMixCurrencies() {
		LedgerAccount revenueUgx = LedgerAccount.platform(PLATFORM_REVENUE, "UGX");

		assertThatExceptionOfType(InvalidPostingException.class)
			.isThrownBy(() -> posting(List.of(PostingLine.debit(RECEIPTS_ETB, etb("100.00")),
					PostingLine.credit(revenueUgx, Money.of("100", "UGX")))))
			.withMessage("A posting has one currency: payment-received is in ETB but has a line in UGX");
	}

	@Test
	void aLineAmountMustBePositiveAndInItsAccountsCurrency() {
		assertThatExceptionOfType(InvalidPostingException.class)
			.isThrownBy(() -> PostingLine.debit(RECEIPTS_ETB, etb("0.00")));
		assertThatExceptionOfType(InvalidPostingException.class)
			.isThrownBy(() -> PostingLine.credit(RECEIPTS_ETB, etb("-5.00")));
		assertThatExceptionOfType(InvalidPostingException.class)
			.isThrownBy(() -> PostingLine.debit(RECEIPTS_ETB, Money.of("100", "UGX")))
			.withMessageContaining("is not in its account's currency ETB");
	}

	@Test
	void messagesNeverContainAmountsOrProviderIds() {
		UUID provider = UuidV7.next();
		LedgerAccount pending = LedgerAccount.provider(PROVIDER_PAYABLES_PENDING, provider, "ETB");

		assertThat(pending).hasToString("PROVIDER_PAYABLES_PENDING ETB (provider account)");
		assertThat(RECEIPTS_ETB).hasToString("CUSTOMER_RECEIPTS ETB");
		assertThatExceptionOfType(InvalidPostingException.class)
			.isThrownBy(() -> PostingLine.credit(pending, etb("-731.25")))
			.withMessageNotContaining("731")
			.withMessageNotContaining(provider.toString());
		assertThatExceptionOfType(InvalidPostingException.class)
			.isThrownBy(() -> posting(List.of(PostingLine.debit(RECEIPTS_ETB, etb("731.25")),
					PostingLine.credit(pending, etb("731.20")))))
			.withMessageNotContaining("731")
			.withMessageNotContaining(provider.toString());
	}

	@Test
	void viewsPrintIdsStatusAndCurrencyButNeverProviderIdsOrAmounts() {
		// Fixed IDs that contain the amounts' digits ("731", "1463", "71662"), so the check below must
		// tell an amount from the same digits inside a printed ID. Random IDs made it flaky.
		Instant at = Instant.parse("2026-12-20T10:00:00Z");
		EarningView earning = new EarningView(UUID.fromString("01937310-7310-7731-8731-731025731463"),
				"test:01937310-1463-7146-8716-716620731025", UUID.fromString("01937310-7162-7731-8146-731071662146"),
				LedgerReference.of("scheduling.occurrence", UUID.fromString("01937310-7312-7146-8716-146373107316")),
				"pay-rule-v1", EarningStatus.PENDING, etb("731.25"), etb("14.63"), etb("716.62"), at, at, 1, at, at);
		NewEarning request = new NewEarning("assignment:01937310-7313-7731-8146-716627310731:pay",
				earning.providerId(), earning.reference(), null, etb("731.25"), at);
		ProviderBalancesView balances = new ProviderBalancesView(earning.providerId(), "ETB", etb("731.25"),
				etb("14.63"), etb("716.62"), etb("0"));
		LedgerTransactionView posting = new LedgerTransactionView(UUID.fromString("01937310-7314-7731-8716-731251463716"),
				"key", "earning-released", earning.reference(), "ETB", earning.id(), null, Actor.system("test"), null,
				null, at, List.of());
		EarningTransitionOutcome outcome = new EarningTransitionOutcome(earning,
				EarningTransitions.TABLE.apply(EarningStatus.PENDING, EarningEvent.RELEASE, Actor.system("test"),
						new EarningContext(Instant.parse("2026-12-20T10:00:00Z"), Instant.parse("2026-12-20T10:00:00Z"),
								null)),
				posting);

		assertThat(earning.toString()).contains(earning.id().toString(), "PENDING", "ETB");
		assertThat(request.toString()).contains(request.sourceKey(), "ETB");
		assertThat(balances).hasToString("ProviderBalancesView[currency=ETB]");
		assertThat(outcome.toString()).contains(earning.id().toString(), "PENDING --RELEASE--> AVAILABLE",
				posting.id().toString());
		for (Object view : List.of(earning, request, balances, outcome)) {
			assertThat(view.toString()).as(view.getClass().getSimpleName())
				.doesNotContain(earning.providerId().toString())
				.doesNotContainPattern(amount("731.25"))
				.doesNotContainPattern(amount("14.63"))
				.doesNotContainPattern(amount("716.62"));
		}
	}

	@Test
	void anAmountIsFoundAsANumberButNotAsDigitsInsideAnId() {
		assertThat("EarningView[gross=ETB 731.2500]").containsPattern(amount("731.25"));
		assertThat("gross=731").containsPattern(amount("731.25"));
		assertThat("-731.25").containsPattern(amount("731.25"));
		assertThat("id=01937310-7310-7731-8731-731025731463").doesNotContainPattern(amount("731.25"));
		assertThat("id=01937310-1463-7146-8716-716620731025").doesNotContainPattern(amount("14.63"))
			.doesNotContainPattern(amount("716.62"));
	}

	/**
	 * A number in printed text that shows the amount: its whole part, optionally followed by its
	 * decimals (with trailing zeros), not touching other letters or digits. A UUID's groups are 4, 8
	 * or 12 hex digits, so its digits never form such a number while the whole part has another length.
	 */
	private static Pattern amount(String amount) {
		String[] parts = amount.split("\\.");
		String number = Pattern.quote(parts[0]) + "(?:\\." + Pattern.quote(parts[1]) + "0*)?";
		return Pattern.compile("(?<![0-9A-Za-z])" + number + "(?![0-9A-Za-z])");
	}

	@Test
	void aReversedLineKeepsItsAccountAndAmountOnTheOtherSide() {
		PostingLine line = PostingLine.debit(RECEIPTS_ETB, etb("12.50"));

		assertThat(line.reversed()).isEqualTo(PostingLine.credit(RECEIPTS_ETB, etb("12.50")));
		assertThat(line.reversed().reversed()).isEqualTo(line);
	}

	@Test
	void providerAccountsNeedAProviderAndPlatformAccountsHaveNone() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new LedgerAccount(PROVIDER_PAYABLES_PENDING, null, "ETB"))
			.withMessage("PROVIDER_PAYABLES_PENDING is held per provider: give the provider");
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new LedgerAccount(PLATFORM_REVENUE, UuidV7.next(), "ETB"))
			.withMessage("PLATFORM_REVENUE is a platform account: it has no provider");
	}

	@Test
	void sourceKeysAndRuleNamesAreChecked() {
		List<PostingLine> lines = List.of(PostingLine.debit(RECEIPTS_ETB, etb("1.00")),
				PostingLine.credit(REVENUE_ETB, etb("1.00")));

		assertThatIllegalArgumentException()
			.isThrownBy(() -> new Posting("Payment Received", PAYMENT, "key", "ETB", lines, null, null));
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new Posting("payment-received", PAYMENT, " ", "ETB", lines, null, null));
		assertThatIllegalArgumentException().isThrownBy(
				() -> new Posting("payment-received", PAYMENT, "k".repeat(201), "ETB", lines, null, null));
		assertThatIllegalArgumentException().isThrownBy(() -> LedgerReference.of("Billing Payment", UuidV7.next()));
	}

	private static Posting posting(List<PostingLine> lines) {
		return new Posting("payment-received", PAYMENT, "payment-received:" + PAYMENT, "ETB", lines, null, null);
	}

	private static Money etb(String amount) {
		return Money.of(amount, "ETB");
	}

}
