package com.homeservice.api.ledger;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * One change to what the provider is owed, recorded in a statement's period (ledger.yaml
 * PayStatementLine).
 *
 * @param kind what it is
 * @param recordedAt when the ledger recorded it; this decides its period
 * @param amount its effect on what the provider is owed
 * @param earning for EARNING and EARNING_REVERSED, the earning
 * @param withheld for EARNING, the tax withheld; for EARNING_REVERSED, minus the tax handed back
 * @param tipShareId for TIP, the tip share
 * @param payoutItemId for PAYOUT, the payout item paid
 */
public record PayStatementLineView(PayStatementLineKind kind, Instant recordedAt, Money amount,
		@Nullable EarningView earning, @Nullable Money withheld, @Nullable UUID tipShareId,
		@Nullable UUID payoutItemId) {

	public PayStatementLineView {
		Objects.requireNonNull(kind, "kind");
		Objects.requireNonNull(recordedAt, "recordedAt");
		Objects.requireNonNull(amount, "amount");
	}

	/** For EARNING, its pay lines. */
	public List<EarningPayLine> payLines() {
		return (this.kind == PayStatementLineKind.EARNING && this.earning != null) ? this.earning.payLines() : List.of();
	}

	/** For logs: the kind and the time, never the amounts. */
	@Override
	public String toString() {
		return "PayStatementLineView[kind=" + this.kind + ", recordedAt=" + this.recordedAt + "]";
	}

}
