package com.homeservice.api.billing.web;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

import com.homeservice.api.billing.CreditNoteReason;
import com.homeservice.api.billing.CreditNoteView;
import com.homeservice.api.billing.InvoiceItem;
import com.homeservice.api.billing.InvoiceKind;
import com.homeservice.api.billing.InvoiceLineView;
import com.homeservice.api.billing.InvoiceStatus;
import com.homeservice.api.billing.InvoiceView;
import com.homeservice.api.billing.PaymentAllocationView;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.MoneyAmount;

/**
 * The response records of the invoice endpoints, one per contract schema. Enum fields are the
 * enums themselves, so the derived OpenAPI document lists the contract's values; fields that may be
 * absent are left out when they have no value.
 */
final class InvoiceResponses {

	private InvoiceResponses() {
	}

	/** Contract schema {@code Invoice}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record InvoiceResponse(UUID id, UUID agreementId, InvoiceKind kind, InvoiceStatus status, @Nullable String number,
			UUID payerCustomerId, @Nullable UUID billingScheduleId, @Nullable Integer periodNumber,
			@Nullable LocalDate periodStartsOn, @Nullable LocalDate periodEndsOn, @Nullable Instant issuedAt,
			@Nullable Instant dueAt, @Nullable Instant overdueAt, MoneyAmount total, MoneyAmount credited,
			MoneyAmount paid, MoneyAmount balance, List<InvoiceLineResponse> lines,
			List<CreditNoteResponse> creditNotes, List<PaymentResponse> payments) {

		static InvoiceResponse from(InvoiceView invoice, List<CreditNoteView> creditNotes,
				List<PaymentAllocationView> payments, CurrencyDefinition currency) {
			return new InvoiceResponse(invoice.id(), invoice.agreementId(), invoice.kind(), invoice.status(),
					invoice.number(), invoice.payerCustomerId(), invoice.billingScheduleId(), invoice.periodNumber(),
					invoice.periodStartsOn(), invoice.periodEndsOn(), invoice.issuedAt(), invoice.dueAt(),
					invoice.overdueAt(), MoneyAmount.of(invoice.total(), currency),
					MoneyAmount.of(invoice.credited(), currency), MoneyAmount.of(invoice.paid(), currency),
					MoneyAmount.of(invoice.balance(), currency),
					invoice.lines().stream().map(line -> InvoiceLineResponse.from(line, currency)).toList(),
					creditNotes.stream().map(note -> CreditNoteResponse.from(note, currency)).toList(),
					payments.stream().map(payment -> PaymentResponse.from(payment, currency)).toList());
		}

	}

	/** Contract schema {@code InvoiceSummary}: an invoice without its lines, credit notes and payments. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record InvoiceSummaryResponse(UUID id, UUID agreementId, InvoiceKind kind, InvoiceStatus status,
			@Nullable String number, UUID payerCustomerId, @Nullable UUID billingScheduleId,
			@Nullable Integer periodNumber, @Nullable LocalDate periodStartsOn, @Nullable LocalDate periodEndsOn,
			@Nullable Instant issuedAt, @Nullable Instant dueAt, @Nullable Instant overdueAt, MoneyAmount total,
			MoneyAmount credited, MoneyAmount paid, MoneyAmount balance) {

		static InvoiceSummaryResponse from(InvoiceView invoice, CurrencyDefinition currency) {
			return new InvoiceSummaryResponse(invoice.id(), invoice.agreementId(), invoice.kind(), invoice.status(),
					invoice.number(), invoice.payerCustomerId(), invoice.billingScheduleId(), invoice.periodNumber(),
					invoice.periodStartsOn(), invoice.periodEndsOn(), invoice.issuedAt(), invoice.dueAt(),
					invoice.overdueAt(), MoneyAmount.of(invoice.total(), currency),
					MoneyAmount.of(invoice.credited(), currency), MoneyAmount.of(invoice.paid(), currency),
					MoneyAmount.of(invoice.balance(), currency));
		}

	}

	/** Contract schema {@code InvoiceList}. */
	record InvoiceListResponse(List<InvoiceSummaryResponse> items) {

	}

	/** Contract schema {@code InvoiceLine}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record InvoiceLineResponse(int lineNumber, InvoiceItem item, int quantity, MoneyAmount unitAmount,
			MoneyAmount amount, @Nullable UUID occurrenceId, @Nullable UUID priceSnapshotId) {

		static InvoiceLineResponse from(InvoiceLineView line, CurrencyDefinition currency) {
			return new InvoiceLineResponse(line.lineNumber(), line.item(), line.quantity(),
					MoneyAmount.of(line.unitAmount(), currency), MoneyAmount.of(line.amount(), currency),
					line.occurrenceId(), line.priceSnapshotId());
		}

	}

	/** Contract schema {@code CreditNote}. */
	record CreditNoteResponse(UUID id, String number, CreditNoteReason reason, MoneyAmount amount, Instant issuedAt) {

		static CreditNoteResponse from(CreditNoteView note, CurrencyDefinition currency) {
			return new CreditNoteResponse(note.id(), note.number(), note.reason(), MoneyAmount.of(note.amount(), currency),
					note.issuedAt());
		}

	}

	/** Contract schema {@code InvoicePayment}. */
	record PaymentResponse(UUID paymentId, MoneyAmount amount, Instant allocatedAt) {

		static PaymentResponse from(PaymentAllocationView payment, CurrencyDefinition currency) {
			return new PaymentResponse(payment.paymentId(), MoneyAmount.of(payment.amount(), currency),
					payment.allocatedAt());
		}

	}

}
