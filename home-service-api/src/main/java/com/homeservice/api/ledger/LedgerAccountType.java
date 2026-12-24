package com.homeservice.api.ledger;

/**
 * The chart of accounts (Design §10.8). Each market has one account of each platform type per
 * currency, and each provider has one account of each provider type per currency.
 * <p>
 * The normal side is the side that increases the account: a balance is reported in that
 * direction, so it is positive in normal use. Provider payables are split by earning state, so a
 * provider's pending, available and in-payout balances are each the sum of one account's entries.
 * Paid and reversed earnings have left the provider's payables.
 */
public enum LedgerAccountType {

	/**
	 * Money received from customers through the gateways and not yet paid out or refunded, net of
	 * gateway fees. For now this is a single gateway clearing account: refunds and provider payouts
	 * are paid out of it too. Separate accounts per gateway, settlement and payout clearing come with
	 * reconciliation and payout batches (P1.F2).
	 */
	CUSTOMER_RECEIPTS(EntrySide.DEBIT, false),

	/**
	 * The platform's revenue: customer payments, less the provider pay accrued against them. The
	 * platform margin is reported from it (Design §10.8), never configured.
	 * <p>
	 * OPEN-QUESTION: (P0.27 pull request, open question 3) the revenue treatment is not decided:
	 * when revenue is recognised, whether provider pay is netted from it (agent) or is a cost of
	 * service (principal), and how VAT is separated. See {@code PostingRules}. Because pay is
	 * debited here, the balance can go negative, for example when a late-cancellation share,
	 * guaranteed hours or postpaid work accrues pay before (or without) a customer payment.
	 */
	PLATFORM_REVENUE(EntrySide.CREDIT, false),

	/** What the platform owes a provider for earnings still in their hold (dispute window). */
	PROVIDER_PAYABLES_PENDING(EntrySide.CREDIT, true),

	/** What the platform owes a provider for earnings eligible for payout. */
	PROVIDER_PAYABLES_AVAILABLE(EntrySide.CREDIT, true),

	/** What the platform owes a provider for earnings in a payout that is not yet confirmed. */
	PROVIDER_PAYABLES_IN_PAYOUT(EntrySide.CREDIT, true),

	/** Tips customers paid for a provider, owed to that provider. */
	TIPS_PAYABLE(EntrySide.CREDIT, true),

	/** Refunds to customers (a contra-revenue account). */
	REFUNDS(EntrySide.DEBIT, false),

	/** Fees the payment gateways charged (an expense). */
	GATEWAY_FEES(EntrySide.DEBIT, false),

	/** Tax withheld from provider pay, owed to the tax authority (Design §10.8, §19). */
	TAXES_WITHHELD(EntrySide.CREDIT, false);

	private final EntrySide normalSide;

	private final boolean heldPerProvider;

	LedgerAccountType(EntrySide normalSide, boolean heldPerProvider) {
		this.normalSide = normalSide;
		this.heldPerProvider = heldPerProvider;
	}

	/** The side that increases the account. */
	public EntrySide normalSide() {
		return this.normalSide;
	}

	/** Whether each provider has their own account of this type. */
	public boolean heldPerProvider() {
		return this.heldPerProvider;
	}

}
