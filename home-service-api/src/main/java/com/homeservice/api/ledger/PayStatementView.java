package com.homeservice.api.ledger;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

import com.homeservice.api.shared.money.Money;

/**
 * A provider's pay statement for one period of the market's time zone (ledger.yaml, PAY
 * STATEMENTS): every line recorded in it, in the order recorded, and its totals. Built from the
 * immutable ledger entries, so a CLOSED statement never changes.
 *
 * @param periodStart the period's first local date
 * @param periodEnd the period's last local date, inclusive
 * @param closed whether the period has ended (CLOSED) or not (OPEN)
 * @param currency the market's currency, of every amount
 * @param gross the gross pay of the earnings recorded in the period
 * @param withheld the tax withheld from them (positive, deducted)
 * @param reversed the net of the earnings reversed in the period (zero or negative)
 * @param tips the tips received in the period
 * @param net {@code gross - withheld + reversed + tips}, the sum of the lines' amounts
 * @param lines the lines, in the order recorded
 */
public record PayStatementView(LocalDate periodStart, LocalDate periodEnd, boolean closed, String currency,
		Money gross, Money withheld, Money reversed, Money tips, Money net, List<PayStatementLineView> lines) {

	public PayStatementView {
		Objects.requireNonNull(periodStart, "periodStart");
		Objects.requireNonNull(periodEnd, "periodEnd");
		Objects.requireNonNull(currency, "currency");
		Objects.requireNonNull(gross, "gross");
		Objects.requireNonNull(withheld, "withheld");
		Objects.requireNonNull(reversed, "reversed");
		Objects.requireNonNull(tips, "tips");
		Objects.requireNonNull(net, "net");
		lines = List.copyOf(lines);
	}

	/** For logs: the period and the currency, never the amounts. */
	@Override
	public String toString() {
		return "PayStatementView[periodStart=" + this.periodStart + ", closed=" + this.closed + ", currency="
				+ this.currency + "]";
	}

}
