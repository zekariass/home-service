package com.homeservice.api.ledger;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.ledger.persistence.LedgerJdbcRepository;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;

/**
 * The ledger (Design §10.8): records the money side of business events with the posting rules,
 * corrects mistakes with reversing transactions, and answers balance queries.
 * <p>
 * <b>Recording.</b> Each {@code record...} method applies one posting rule ({@code PostingRules})
 * in its own transaction, or in the caller's if one is active, so the business change and its
 * ledger entries commit together. Amounts must already be rounded to the currency's precision. A
 * business event posted again (same rule and reference) returns the first transaction instead of
 * posting twice.
 * <p>
 * <b>Immutability.</b> Transactions and entries are never changed or deleted, here or in the
 * database. A correction is {@link #reverse}: a new transaction with every line on the opposite
 * side.
 * <p>
 * <b>Market scope.</b> Like every published service this works in the caller's
 * {@link MarketScope}, entered before the transaction starts, and throws
 * {@link com.homeservice.api.shared.market.MarketScopeRequiredException} without one.
 */
@Service
public class LedgerService {

	/** Who may correct the ledger. Customers, providers and gateways never reverse entries. */
	private static final Set<ActorType> REVERSING_ACTORS = EnumSet.of(ActorType.STAFF, ActorType.SYSTEM);

	private final LedgerPoster poster;

	private final LedgerJdbcRepository repository;

	private final AuditLog auditLog;

	LedgerService(LedgerPoster poster, LedgerJdbcRepository repository, AuditLog auditLog) {
		this.poster = poster;
		this.repository = repository;
		this.auditLog = auditLog;
	}

	/** A customer payment confirmed by the gateway: {@code payment-received}. */
	@Transactional
	public LedgerTransactionView recordPaymentReceived(LedgerReference payment, Money amount, Actor actor) {
		return this.poster.post(PostingRules.paymentReceived(payment, amount), actor, null).transaction();
	}

	/** A fee a gateway charged: {@code gateway-fee-charged}. */
	@Transactional
	public LedgerTransactionView recordGatewayFee(LedgerReference charge, Money fee, Actor actor) {
		return this.poster.post(PostingRules.gatewayFeeCharged(charge, fee), actor, null).transaction();
	}

	/** A refund paid back to a customer: {@code refund-issued}. */
	@Transactional
	public LedgerTransactionView recordRefund(LedgerReference refund, Money amount, Actor actor) {
		return this.poster.post(PostingRules.refundIssued(refund, amount), actor, null).transaction();
	}

	/** A tip a customer paid for a provider: {@code tip-received}. */
	@Transactional
	public LedgerTransactionView recordTip(LedgerReference tip, UUID providerId, Money amount, Actor actor) {
		return this.poster.post(PostingRules.tipReceived(tip, providerId, amount), actor, null).transaction();
	}

	/**
	 * Corrects a transaction with a reversing one: the same lines on the opposite sides. The
	 * original stays as it was. A transaction is reversed at most once: reversing it again returns
	 * the first reversal. The reversal is audited.
	 * @param reason why, kept on the reversing transaction (never personal data)
	 * @throws LedgerTransactionNotFoundException if the market has no such transaction
	 * @throws LedgerReversalNotAllowedException if it belongs to an earning (reverse the earning
	 * instead), is itself a reversal, or the actor is not staff or the system
	 */
	@Transactional
	public LedgerTransactionView reverse(UUID transactionId, Actor actor, String reason) {
		Objects.requireNonNull(actor, "actor");
		if (!REVERSING_ACTORS.contains(actor.type())) {
			throw new LedgerReversalNotAllowedException(
					"Only staff or the system may reverse a ledger transaction, not " + actor.type());
		}
		if (reason == null || reason.isBlank()) {
			throw new IllegalArgumentException("A reversal needs a reason");
		}
		UUID marketId = MarketScope.require();
		LedgerTransactionView original = this.repository.findTransaction(marketId, transactionId)
			.orElseThrow(() -> new LedgerTransactionNotFoundException(transactionId));
		if (original.earningId() != null) {
			throw new LedgerReversalNotAllowedException("Ledger transaction " + transactionId + " belongs to earning "
					+ original.earningId() + ": reverse the earning, so its status and the ledger stay in step");
		}
		if (original.reversesTransactionId() != null) {
			throw new LedgerReversalNotAllowedException("Ledger transaction " + transactionId
					+ " is a reversal; post the original business event again instead of reversing the reversal");
		}
		Posting posting = PostingRules.reversalOf(original);
		LedgerPoster.Posted reversal = this.poster.post(posting, actor, reason);
		if (reversal.created()) {
			Map<String, Object> details = new LinkedHashMap<>();
			details.put("reversalTransactionId", reversal.transaction().id().toString());
			details.put("postingRule", original.postingRule());
			details.put("amount", posting.total().amount().toPlainString());
			details.put("currency", original.currency());
			this.auditLog.append(new AuditRecord(actor, "ledger.transaction.reversed", "ledger.transaction",
					transactionId.toString(), marketId, details));
		}
		return reversal.transaction();
	}

	/**
	 * @throws LedgerTransactionNotFoundException if the market has no such transaction
	 */
	@Transactional(readOnly = true)
	public LedgerTransactionView getTransaction(UUID transactionId) {
		return this.repository.findTransaction(MarketScope.require(), transactionId)
			.orElseThrow(() -> new LedgerTransactionNotFoundException(transactionId));
	}

	/** The balance of one account on its normal side: the sum of its entries. */
	@Transactional(readOnly = true)
	public Money balance(LedgerAccount account) {
		return accountBalance(account).balance();
	}

	/** The debit and credit totals and the balance of one account. */
	@Transactional(readOnly = true)
	public AccountBalanceView accountBalance(LedgerAccount account) {
		return this.repository.balanceOf(MarketScope.require(), account);
	}

	/** Every entry of one account, oldest first. */
	@Transactional(readOnly = true)
	public List<LedgerEntryView> entries(LedgerAccount account) {
		return this.repository.entriesOf(MarketScope.require(), account);
	}

	/** What the platform owes one provider in one currency, by earning state, plus tips. */
	@Transactional(readOnly = true)
	public ProviderBalancesView providerBalances(UUID providerId, String currency) {
		Map<LedgerAccountType, AccountBalanceView> balances = this.repository.providerBalances(MarketScope.require(),
				providerId, currency);
		return new ProviderBalancesView(providerId, currency,
				balanceOr0(balances, LedgerAccountType.PROVIDER_PAYABLES_PENDING, currency),
				balanceOr0(balances, LedgerAccountType.PROVIDER_PAYABLES_AVAILABLE, currency),
				balanceOr0(balances, LedgerAccountType.PROVIDER_PAYABLES_IN_PAYOUT, currency),
				balanceOr0(balances, LedgerAccountType.TIPS_PAYABLE, currency));
	}

	/**
	 * The totals of every account of the current market in one currency. Because every
	 * transaction balances, the accounts' debits minus credits add up to zero.
	 */
	@Transactional(readOnly = true)
	public List<AccountBalanceView> trialBalance(String currency) {
		return this.repository.trialBalance(MarketScope.require(), currency);
	}

	private static Money balanceOr0(Map<LedgerAccountType, AccountBalanceView> balances, LedgerAccountType type,
			String currency) {
		AccountBalanceView balance = balances.get(type);
		return (balance != null) ? balance.balance() : Money.zero(currency);
	}

}
