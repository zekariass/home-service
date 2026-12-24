package com.homeservice.api.ledger;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * A balanced set of ledger lines for one business event, as built by a posting rule
 * ({@code PostingRules}). The constructor enforces the double-entry rules, so an invalid posting
 * cannot exist:
 * <ul>
 * <li>at least two lines;</li>
 * <li>every line in the posting's currency (no mixed currencies);</li>
 * <li>the debits equal the credits, exactly.</li>
 * </ul>
 * The database checks the same rules again when the transaction commits.
 *
 * @param rule the posting rule's name in lower-case kebab case, for example
 * {@code payment-received}
 * @param reference the business record the posting is about
 * @param sourceKey identifies the business event: posting the same source key twice creates one
 * ledger transaction
 * @param currency the ISO 4217 code every line uses
 * @param lines the lines, in order
 * @param earningId the earning whose lifecycle this posting belongs to, if any
 * @param reversesTransactionId the transaction this posting reverses, if it is a reversal
 */
public record Posting(String rule, LedgerReference reference, String sourceKey, String currency,
		List<PostingLine> lines, @Nullable UUID earningId, @Nullable UUID reversesTransactionId) {

	private static final Pattern RULE = Pattern.compile("[a-z][a-z0-9]*(-[a-z0-9]+)*");

	/** Longest source key accepted. */
	public static final int MAX_SOURCE_KEY_LENGTH = 200;

	public Posting {
		Objects.requireNonNull(rule, "rule");
		Objects.requireNonNull(reference, "reference");
		Objects.requireNonNull(sourceKey, "sourceKey");
		Objects.requireNonNull(currency, "currency");
		if (!RULE.matcher(rule).matches()) {
			throw new IllegalArgumentException("Posting rule must be lower-case kebab case: " + rule);
		}
		if (sourceKey.isBlank() || sourceKey.length() > MAX_SOURCE_KEY_LENGTH) {
			throw new IllegalArgumentException(
					"Source key must be 1 to " + MAX_SOURCE_KEY_LENGTH + " characters: '" + sourceKey + "'");
		}
		lines = List.copyOf(lines);
		if (lines.size() < 2) {
			throw new InvalidPostingException(
					"A posting needs at least two lines, but " + rule + " has " + lines.size());
		}
		Money debits = Money.zero(currency);
		Money credits = Money.zero(currency);
		for (PostingLine line : lines) {
			if (!line.amount().currency().equals(currency)) {
				throw new InvalidPostingException("A posting has one currency: " + rule + " is in " + currency
						+ " but has a line in " + line.amount().currency());
			}
			if (line.side() == EntrySide.DEBIT) {
				debits = debits.plus(line.amount());
			}
			else {
				credits = credits.plus(line.amount());
			}
		}
		if (!debits.equals(credits)) {
			// No amounts in the message: it may reach logs.
			throw new InvalidPostingException("A posting must balance: the debits and credits of " + rule + " differ");
		}
	}

	/** The total of the debits, which equals the total of the credits. */
	public Money total() {
		return this.lines.stream()
			.filter(line -> line.side() == EntrySide.DEBIT)
			.map(PostingLine::amount)
			.reduce(Money.of(BigDecimal.ZERO, this.currency), Money::plus);
	}

}
