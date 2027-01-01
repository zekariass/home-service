package com.homeservice.api.ledger.web;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.homeservice.api.ledger.EarningBalanceView;
import com.homeservice.api.ledger.EarningDetailView;
import com.homeservice.api.ledger.EarningHoldKind;
import com.homeservice.api.ledger.EarningHoldView;
import com.homeservice.api.ledger.EarningPage;
import com.homeservice.api.ledger.EarningPayLine;
import com.homeservice.api.ledger.EarningReversalStatus;
import com.homeservice.api.ledger.EarningReversalView;
import com.homeservice.api.ledger.EarningStatus;
import com.homeservice.api.ledger.EarningView;
import com.homeservice.api.ledger.LedgerReference;
import com.homeservice.api.ledger.PayStatementLineKind;
import com.homeservice.api.ledger.PayStatementLineView;
import com.homeservice.api.ledger.PayStatementPage;
import com.homeservice.api.ledger.PayStatementView;
import com.homeservice.api.ledger.payrules.PayRuleType;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.money.MoneyAmount;

/**
 * The response bodies of ledger.yaml, mapped by hand from the ledger's views. A provider's records
 * never carry a staff reason, a hold's record or the reversal request (Q7).
 */
final class LedgerResponses {

	private LedgerResponses() {
	}

	private static MoneyAmount money(Money money, CurrencyDefinitions currencies) {
		return MoneyAmount.of(money, currencies.require(money.currency()));
	}

	/** ledger.yaml EarningReference. */
	record EarningReferenceResponse(String type, UUID id) {

		static EarningReferenceResponse from(LedgerReference reference) {
			return new EarningReferenceResponse(reference.type(), reference.id());
		}

	}

	enum LineKind {

		PAY, WITHHOLDING

	}

	/** ledger.yaml EarningLine: the pay lines, then the withholding; they add up to the net. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record EarningLineResponse(LineKind kind, @Nullable PayRuleType payRuleType, @Nullable String ruleId,
			@Nullable Integer paidMinutes, MoneyAmount amount) {

		static List<EarningLineResponse> from(EarningView earning, CurrencyDefinitions currencies) {
			List<EarningLineResponse> lines = new ArrayList<>();
			if (earning.payLines().isEmpty()) {
				// An earning recorded without its pay lines: one PAY line of its gross.
				lines.add(new EarningLineResponse(LineKind.PAY, null, null, null, money(earning.gross(), currencies)));
			}
			for (EarningPayLine line : earning.payLines()) {
				lines.add(new EarningLineResponse(LineKind.PAY, line.type(), line.ruleId(), line.paidMinutes(),
						money(line.amount(), currencies)));
			}
			if (earning.withheld().isPositive()) {
				lines.add(new EarningLineResponse(LineKind.WITHHOLDING, null, null, null,
						money(earning.withheld().negate(), currencies)));
			}
			return lines;
		}

	}

	// Providers

	// OPEN-QUESTION: (P1.F0-C, ledger.yaml Q7) what a provider sees of a hold or a reversal.
	// Placeholder: only onHold and, for a reversed earning, reversedAt; never the staff reason or the
	// record that holds it (they may hold a customer's complaint).

	/** ledger.yaml MyEarningSummary. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MyEarningSummaryResponse(UUID id, EarningReferenceResponse reference, @Nullable UUID occurrenceId,
			@Nullable UUID assignmentId, EarningStatus status, MoneyAmount net, Instant workCompletedAt,
			@Nullable Instant availableAt, boolean onHold, Instant statusChangedAt) {

		static MyEarningSummaryResponse from(EarningView earning, CurrencyDefinitions currencies) {
			return new MyEarningSummaryResponse(earning.id(), EarningReferenceResponse.from(earning.reference()),
					earning.occurrenceId(), earning.assignmentId(), earning.status(), money(earning.net(), currencies),
					earning.workCompletedAt(), pendingUntil(earning), earning.held(), earning.statusChangedAt());
		}

	}

	/** ledger.yaml MyEarningList. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MyEarningListResponse(List<MyEarningSummaryResponse> items, @Nullable String nextCursor) {

		static MyEarningListResponse from(EarningPage page, CurrencyDefinitions currencies) {
			return new MyEarningListResponse(
					page.items().stream().map(earning -> MyEarningSummaryResponse.from(earning, currencies)).toList(),
					page.nextCursor());
		}

	}

	/** ledger.yaml MyEarning. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MyEarningResponse(UUID id, EarningReferenceResponse reference, @Nullable UUID occurrenceId,
			@Nullable UUID assignmentId, EarningStatus status, MoneyAmount gross, MoneyAmount withheld, MoneyAmount net,
			List<EarningLineResponse> lines, Instant workCompletedAt, @Nullable Instant availableAt, boolean onHold,
			@Nullable Instant reversedAt, Instant statusChangedAt) {

		static MyEarningResponse from(EarningView earning, CurrencyDefinitions currencies) {
			return new MyEarningResponse(earning.id(), EarningReferenceResponse.from(earning.reference()),
					earning.occurrenceId(), earning.assignmentId(), earning.status(), money(earning.gross(), currencies),
					money(earning.withheld(), currencies), money(earning.net(), currencies),
					EarningLineResponse.from(earning, currencies), earning.workCompletedAt(), pendingUntil(earning),
					earning.held(), (earning.status() == EarningStatus.REVERSED) ? earning.statusChangedAt() : null,
					earning.statusChangedAt());
		}

	}

	private static @Nullable Instant pendingUntil(EarningView earning) {
		return (earning.status() == EarningStatus.PENDING) ? earning.availableAt() : null;
	}

	/** ledger.yaml EarningBalance. */
	record EarningBalanceResponse(String currency, MoneyAmount pending, MoneyAmount available, MoneyAmount inPayout,
			MoneyAmount tips, MoneyAmount paid) {

		static EarningBalanceResponse from(EarningBalanceView balance, CurrencyDefinitions currencies) {
			return new EarningBalanceResponse(balance.currency(), money(balance.pending(), currencies),
					money(balance.available(), currencies), money(balance.inPayout(), currencies),
					money(balance.tips(), currencies), money(balance.paid(), currencies));
		}

	}

	/** ledger.yaml EarningBalanceList. */
	record EarningBalanceListResponse(List<EarningBalanceResponse> items) {

		static EarningBalanceListResponse from(List<EarningBalanceView> balances, CurrencyDefinitions currencies) {
			return new EarningBalanceListResponse(
					balances.stream().map(balance -> EarningBalanceResponse.from(balance, currencies)).toList());
		}

	}

	// Pay statements

	enum StatementStatus {

		OPEN, CLOSED

	}

	/** ledger.yaml PayStatementTotals. */
	record PayStatementTotalsResponse(MoneyAmount gross, MoneyAmount withheld, MoneyAmount reversed, MoneyAmount tips,
			MoneyAmount net) {

		static PayStatementTotalsResponse from(PayStatementView statement, CurrencyDefinitions currencies) {
			return new PayStatementTotalsResponse(money(statement.gross(), currencies),
					money(statement.withheld(), currencies), money(statement.reversed(), currencies),
					money(statement.tips(), currencies), money(statement.net(), currencies));
		}

	}

	/** ledger.yaml PayStatementSummary. */
	record PayStatementSummaryResponse(LocalDate periodStart, LocalDate periodEnd, StatementStatus status,
			String currency, PayStatementTotalsResponse totals) {

		static PayStatementSummaryResponse from(PayStatementView statement, CurrencyDefinitions currencies) {
			return new PayStatementSummaryResponse(statement.periodStart(), statement.periodEnd(), statusOf(statement),
					statement.currency(), PayStatementTotalsResponse.from(statement, currencies));
		}

	}

	/** ledger.yaml PayStatementList. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record PayStatementListResponse(List<PayStatementSummaryResponse> items, @Nullable String nextCursor) {

		static PayStatementListResponse from(PayStatementPage page, CurrencyDefinitions currencies) {
			return new PayStatementListResponse(
					page.items().stream().map(statement -> PayStatementSummaryResponse.from(statement, currencies)).toList(),
					page.nextCursor());
		}

	}

	/** ledger.yaml PayStatementLine. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record PayStatementLineResponse(PayStatementLineKind kind, Instant recordedAt, MoneyAmount amount,
			@Nullable UUID earningId, @Nullable EarningReferenceResponse reference, @Nullable UUID occurrenceId,
			@Nullable Instant workCompletedAt, @Nullable List<EarningLineResponse> lines, @Nullable MoneyAmount gross,
			@Nullable MoneyAmount withheld, @Nullable UUID tipShareId, @Nullable UUID payoutItemId) {

		static PayStatementLineResponse from(PayStatementLineView line, CurrencyDefinitions currencies) {
			EarningView earning = line.earning();
			boolean accrual = line.kind() == PayStatementLineKind.EARNING;
			return new PayStatementLineResponse(line.kind(), line.recordedAt(), money(line.amount(), currencies),
					(earning != null) ? earning.id() : null,
					(earning != null) ? EarningReferenceResponse.from(earning.reference()) : null,
					(earning != null) ? earning.occurrenceId() : null,
					(earning != null) ? earning.workCompletedAt() : null,
					(accrual && earning != null) ? EarningLineResponse.from(earning, currencies) : null,
					(accrual && earning != null) ? money(earning.gross(), currencies) : null,
					(line.withheld() != null) ? money(line.withheld(), currencies) : null, line.tipShareId(),
					line.payoutItemId());
		}

	}

	/** ledger.yaml PayStatement. */
	record PayStatementResponse(LocalDate periodStart, LocalDate periodEnd, StatementStatus status, String currency,
			PayStatementTotalsResponse totals, List<PayStatementLineResponse> lines) {

		static PayStatementResponse from(PayStatementView statement, CurrencyDefinitions currencies) {
			return new PayStatementResponse(statement.periodStart(), statement.periodEnd(), statusOf(statement),
					statement.currency(), PayStatementTotalsResponse.from(statement, currencies),
					statement.lines().stream().map(line -> PayStatementLineResponse.from(line, currencies)).toList());
		}

	}

	private static StatementStatus statusOf(PayStatementView statement) {
		return statement.closed() ? StatementStatus.CLOSED : StatementStatus.OPEN;
	}

	// Staff

	/** ledger.yaml AdminEarningSummary. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminEarningSummaryResponse(UUID id, UUID providerId, EarningReferenceResponse reference,
			@Nullable UUID occurrenceId, @Nullable UUID assignmentId, EarningStatus status, MoneyAmount gross,
			MoneyAmount withheld, MoneyAmount net, Instant workCompletedAt, Instant availableAt, boolean onHold,
			boolean reversalWaiting, Instant statusChangedAt) {

		static AdminEarningSummaryResponse from(EarningView earning, CurrencyDefinitions currencies) {
			return new AdminEarningSummaryResponse(earning.id(), earning.providerId(),
					EarningReferenceResponse.from(earning.reference()), earning.occurrenceId(), earning.assignmentId(),
					earning.status(), money(earning.gross(), currencies), money(earning.withheld(), currencies),
					money(earning.net(), currencies), earning.workCompletedAt(), earning.availableAt(),
					earning.onHold(), earning.reversalWaiting(), earning.statusChangedAt());
		}

	}

	/** ledger.yaml AdminEarningList. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminEarningListResponse(List<AdminEarningSummaryResponse> items, @Nullable String nextCursor) {

		static AdminEarningListResponse from(EarningPage page, CurrencyDefinitions currencies) {
			return new AdminEarningListResponse(
					page.items().stream().map(earning -> AdminEarningSummaryResponse.from(earning, currencies)).toList(),
					page.nextCursor());
		}

	}

	/** ledger.yaml AdminEarningHold. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminEarningHoldResponse(EarningHoldKind kind, @Nullable EarningReferenceResponse reference,
			@Nullable String reason, @Nullable UUID placedBy, Instant placedAt) {

		static AdminEarningHoldResponse from(EarningHoldView hold) {
			return new AdminEarningHoldResponse(hold.kind(),
					(hold.reference() != null) ? EarningReferenceResponse.from(hold.reference()) : null, hold.reason(),
					hold.placedBy(), hold.placedAt());
		}

	}

	/**
	 * ledger.yaml AdminEarningReversal. {@code approvalId} is never given: the request is not
	 * mirrored in identity's approval queue yet (Follow-ups).
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminEarningReversalResponse(EarningReversalStatus status, String reason, UUID requestedBy,
			Instant requestedAt, @Nullable UUID approvalId, @Nullable UUID decidedBy, @Nullable Instant decidedAt,
			@Nullable String note) {

		static AdminEarningReversalResponse from(EarningReversalView reversal) {
			return new AdminEarningReversalResponse(reversal.status(), reversal.reason(), reversal.requestedBy(),
					reversal.requestedAt(), null, reversal.decidedBy(), reversal.decidedAt(), reversal.note());
		}

	}

	/** ledger.yaml AdminEarning. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminEarningResponse(UUID id, UUID providerId, EarningReferenceResponse reference,
			@Nullable UUID occurrenceId, @Nullable UUID assignmentId, @Nullable String payRuleVersion,
			EarningStatus status, MoneyAmount gross, MoneyAmount withheld, MoneyAmount net,
			List<EarningLineResponse> lines, Instant workCompletedAt, Instant availableAt,
			List<AdminEarningHoldResponse> holds, @Nullable AdminEarningReversalResponse reversal, long lockVersion,
			Instant createdAt, Instant statusChangedAt) {

		static AdminEarningResponse from(EarningDetailView detail, CurrencyDefinitions currencies) {
			EarningView earning = detail.earning();
			return new AdminEarningResponse(earning.id(), earning.providerId(),
					EarningReferenceResponse.from(earning.reference()), earning.occurrenceId(), earning.assignmentId(),
					earning.payRuleVersion(), earning.status(), money(earning.gross(), currencies),
					money(earning.withheld(), currencies), money(earning.net(), currencies),
					EarningLineResponse.from(earning, currencies), earning.workCompletedAt(), earning.availableAt(),
					detail.holds().stream().map(AdminEarningHoldResponse::from).toList(),
					(detail.reversal() != null) ? AdminEarningReversalResponse.from(detail.reversal()) : null,
					earning.version(), earning.createdAt(), earning.statusChangedAt());
		}

	}

}
