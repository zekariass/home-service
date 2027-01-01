package com.homeservice.api.fulfilment.persistence;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.Money;

/**
 * The late-cancellation records (fulfilment_late_cancellations and their shares). Every statement
 * binds {@code :marketId}.
 */
@Component
public class LateCancellationQueries {

	private final JdbcClient jdbc;

	LateCancellationQueries(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** A recorded late cancellation. */
	public record LateCancellationRow(UUID id, @Nullable UUID changeRequestId, UUID agreementId, UUID occurrenceId, String kind,
			@Nullable Money fee, @Nullable UUID invoiceId, @Nullable String feeRefusal, boolean providerCompensated,
			Instant appliedAt) {

	}

	/** One assignment's share. */
	public record ShareRow(UUID assignmentId, UUID providerId, String outcome, @Nullable UUID earningId,
			@Nullable String refusal) {

	}

	/**
	 * Inserts the change request's late cancellation unless it has one, or, without a change request
	 * (kind NO_ACCESS), the occurrence's no-access charge unless it has one.
	 * @return the new row's ID, empty if there is one already (nothing is written)
	 */
	public Optional<UUID> insert(@Nullable UUID changeRequestId, UUID agreementId, UUID occurrenceId, String kind,
			boolean providerCompensated, Instant appliedAt, Instant now) {
		UUID id = UuidV7.next();
		String conflict = (changeRequestId != null) ? "on conflict (market_id, change_request_id) do nothing"
				: "on conflict (market_id, occurrence_id) where kind = 'NO_ACCESS' do nothing";
		int inserted = this.jdbc.sql("""
				insert into fulfilment_late_cancellations (id, market_id, change_request_id, agreement_id, occurrence_id,
				    kind, provider_compensated, applied_at, version, created_at, updated_at)
				values (:id, :marketId, :changeRequestId, :agreementId, :occurrenceId, :kind, :compensated, :appliedAt, 0,
				    :now, :now)
				""" + conflict)
			.param("id", id)
			.param("marketId", MarketScope.require())
			.param("changeRequestId", changeRequestId)
			.param("agreementId", agreementId)
			.param("occurrenceId", occurrenceId)
			.param("kind", kind)
			.param("compensated", providerCompensated)
			.param("appliedAt", at(appliedAt))
			.param("now", at(now))
			.update();
		return (inserted == 1) ? Optional.of(id) : Optional.empty();
	}

	/** Records the fee and the invoice issued for it. */
	public void recordInvoice(UUID id, Money fee, UUID invoiceId, Instant now) {
		int updated = this.jdbc.sql("""
				update fulfilment_late_cancellations
				set fee_amount = :amount, fee_currency = :currency, invoice_id = :invoiceId, version = version + 1,
				    updated_at = :now
				where market_id = :marketId and id = :id and invoice_id is null""")
			.param("amount", fee.amount())
			.param("currency", fee.currency())
			.param("invoiceId", invoiceId)
			.param("now", at(now))
			.param("marketId", MarketScope.require())
			.param("id", id)
			.update();
		if (updated != 1) {
			throw new IllegalStateException("Late cancellation " + id + " already has an invoice");
		}
	}

	/**
	 * Records the fee that billing refused to invoice, and why ({@code fee_refusal}): the fee stays
	 * uninvoiced, for finance.
	 */
	public void recordFeeRefused(UUID id, Money fee, String refusal, Instant now) {
		int updated = this.jdbc.sql("""
				update fulfilment_late_cancellations
				set fee_amount = :amount, fee_currency = :currency, fee_refusal = :refusal, version = version + 1,
				    updated_at = :now
				where market_id = :marketId and id = :id and invoice_id is null and fee_refusal is null""")
			.param("amount", fee.amount())
			.param("currency", fee.currency())
			.param("refusal", refusal)
			.param("now", at(now))
			.param("marketId", MarketScope.require())
			.param("id", id)
			.update();
		if (updated != 1) {
			throw new IllegalStateException("Late cancellation " + id + " already has its fee recorded");
		}
	}

	/** Records one assignment's share; {@code refusal} is the ledger's reason for LEDGER_REFUSED. */
	public void insertShare(UUID lateCancellationId, UUID assignmentId, UUID providerId, String outcome,
			@Nullable UUID earningId, @Nullable String refusal, Instant now) {
		this.jdbc.sql("""
				insert into fulfilment_late_cancellation_shares (id, market_id, late_cancellation_id, assignment_id,
				    provider_id, outcome, earning_id, refusal, version, created_at, updated_at)
				values (:id, :marketId, :lateCancellationId, :assignmentId, :providerId, :outcome, :earningId, :refusal,
				    0, :now, :now)""")
			.param("id", UuidV7.next())
			.param("marketId", MarketScope.require())
			.param("lateCancellationId", lateCancellationId)
			.param("assignmentId", assignmentId)
			.param("providerId", providerId)
			.param("outcome", outcome)
			.param("earningId", earningId)
			.param("refusal", refusal)
			.param("now", at(now))
			.update();
	}

	/** The change request's late cancellation, if one was recorded. */
	public Optional<LateCancellationRow> findByChangeRequest(UUID changeRequestId) {
		return this.jdbc.sql("""
				select id, change_request_id, agreement_id, occurrence_id, kind, fee_amount, fee_currency, invoice_id,
				    fee_refusal, provider_compensated, applied_at
				from fulfilment_late_cancellations
				where market_id = :marketId and change_request_id = :changeRequestId""")
			.param("marketId", MarketScope.require())
			.param("changeRequestId", changeRequestId)
			.query(LateCancellationQueries::row)
			.optional();
	}

	/** The occurrence's no-access charge (kind NO_ACCESS), if one was recorded. */
	public Optional<LateCancellationRow> findNoAccess(UUID occurrenceId) {
		return this.jdbc.sql("""
				select id, change_request_id, agreement_id, occurrence_id, kind, fee_amount, fee_currency, invoice_id,
				    fee_refusal, provider_compensated, applied_at
				from fulfilment_late_cancellations
				where market_id = :marketId and occurrence_id = :occurrenceId and kind = 'NO_ACCESS'""")
			.param("marketId", MarketScope.require())
			.param("occurrenceId", occurrenceId)
			.query(LateCancellationQueries::row)
			.optional();
	}

	private static LateCancellationRow row(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
		BigDecimal amount = rs.getBigDecimal("fee_amount");
		String currency = rs.getString("fee_currency");
		return new LateCancellationRow(rs.getObject("id", UUID.class), rs.getObject("change_request_id", UUID.class),
				rs.getObject("agreement_id", UUID.class), rs.getObject("occurrence_id", UUID.class), rs.getString("kind"),
				(amount != null && currency != null) ? Money.of(amount, currency) : null,
				rs.getObject("invoice_id", UUID.class), rs.getString("fee_refusal"), rs.getBoolean("provider_compensated"),
				rs.getObject("applied_at", OffsetDateTime.class).toInstant());
	}

	/** The shares of a late cancellation, in the order they were recorded. */
	public List<ShareRow> shares(UUID lateCancellationId) {
		return this.jdbc.sql("""
				select assignment_id, provider_id, outcome, earning_id, refusal from fulfilment_late_cancellation_shares
				where market_id = :marketId and late_cancellation_id = :id
				order by id""")
			.param("marketId", MarketScope.require())
			.param("id", lateCancellationId)
			.query((rs, n) -> new ShareRow(rs.getObject("assignment_id", UUID.class),
					rs.getObject("provider_id", UUID.class), rs.getString("outcome"),
					rs.getObject("earning_id", UUID.class), rs.getString("refusal")))
			.list();
	}

	private static OffsetDateTime at(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}

}
