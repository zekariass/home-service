package com.homeservice.api.billing;

import java.util.List;

import com.homeservice.api.billing.persistence.BillingScheduleEntity;
import com.homeservice.api.billing.persistence.CreditNoteEntity;
import com.homeservice.api.billing.persistence.InvoiceEntity;
import com.homeservice.api.billing.persistence.InvoiceLineEntity;
import com.homeservice.api.billing.persistence.PaymentAllocationEntity;

/** Entity-to-view mapping of the billing module. */
final class BillingViews {

	private BillingViews() {
	}

	static InvoiceView invoice(InvoiceEntity invoice, List<InvoiceLineEntity> lines) {
		return new InvoiceView(invoice.id(), invoice.getAgreementId(), invoice.getKind(), invoice.getStatus(),
				invoice.getNumber(), invoice.getPayerCustomerId(), invoice.getBillingScheduleId(),
				invoice.getPeriodNumber(), invoice.getPeriodStartsOn(), invoice.getPeriodEndsOn(), invoice.getIssuedAt(),
				invoice.getDueAt(), invoice.getOverdueAt(), invoice.getTotal(), invoice.getCredited(), invoice.getPaid(),
				invoice.balance(), lines.stream().map(BillingViews::line).toList(), invoice.getVersion());
	}

	static InvoiceLineView line(InvoiceLineEntity line) {
		return new InvoiceLineView(line.getLineNumber(), line.getItem(), line.getQuantity(), line.getUnitAmount(),
				line.getAmount(), line.getOccurrenceId(), line.getPriceSnapshotId());
	}

	static CreditNoteView creditNote(CreditNoteEntity note) {
		return new CreditNoteView(note.id(), note.getInvoiceId(), note.getNumber(), note.getReason(), note.getAmount(),
				note.getIssuedAt(), note.getIssuedBy());
	}

	static PaymentAllocationView allocation(PaymentAllocationEntity allocation) {
		return new PaymentAllocationView(allocation.getPaymentId(), allocation.getInvoiceId(), allocation.getAmount(),
				allocation.getAllocatedAt());
	}

	static BillingScheduleView schedule(BillingScheduleEntity schedule) {
		return new BillingScheduleView(schedule.id(), schedule.getAgreementId(), schedule.getCadence(),
				schedule.getCycleDays(), schedule.getAnchorDate(), schedule.getTimeZone(), schedule.getUnitPrice(),
				schedule.getNextPeriod(), schedule.getNextIssueAt(), schedule.getEndedAt());
	}

}
