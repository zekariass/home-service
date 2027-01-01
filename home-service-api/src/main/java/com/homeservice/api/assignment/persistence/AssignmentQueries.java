package com.homeservice.api.assignment.persistence;

import static com.homeservice.api.assignment.persistence.TimeBlockQueries.at;
import static com.homeservice.api.assignment.persistence.TimeBlockQueries.instant;
import static com.homeservice.api.assignment.persistence.TimeBlockQueries.nullableInstant;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.Money;

/**
 * The JDBC statements on assignments and the lines of their pay ({@code assignments},
 * {@code assignment_pay_lines}; assignment.yaml STATUS DOMAINS, JOB OFFERS, PAY SHOWN UP FRONT,
 * OVERRIDES AND MAKER-CHECKER). Every statement binds {@code :marketId}. Status, mode and reason
 * columns hold their enum names; free text is only in {@code note} and the override's note.
 */
@Component
public class AssignmentQueries {

	private static final String COLUMNS = """
			id, occurrence_id, slot_id, provider_id, role, status, mode, created_by, offered_at, window_opens_at,
			respond_by, sms_requested, hold_id, commitment_id, response, response_channel, responded_at,
			response_recorded_at, response_recorded_by, decline_reason_code, response_device_recorded_at,
			pay_total_amount, pay_total_currency,
			pay_public_holiday, pay_book_ref, pay_book_hash, pay_evaluated_at, override_reason_code, override_flags,
			override_recommended, override_rank, override_note, override_requested_by, override_requested_at,
			approval_id, replaces_assignment_id, approximate_distance_km, ended_at, end_reason, staff_reason_code,
			withdrawal_reason_code, ended_by, late_withdrawal, note, version, created_at""";

	private final JdbcClient jdbc;

	AssignmentQueries(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** The offer of an assignment: when it was sent, when its window opens and when it closes. */
	public record Offer(Instant offeredAt, Instant windowOpensAt, Instant respondBy, boolean smsRequested) {

	}

	/**
	 * The provider's answer, as given in the app or recorded by staff; {@code deviceRecordedAt} is the
	 * app's claim of when the provider tapped, kept and shown, never used for a window.
	 */
	public record Response(String response, String channel, Instant respondedAt, Instant recordedAt,
			@Nullable UUID recordedBy, @Nullable String declineReasonCode, @Nullable Instant deviceRecordedAt) {

	}

	/** One line of the pay shown. */
	public record PayLineRow(String type, Money amount, @Nullable Integer paidMinutes) {

	}

	/** The pay shown, evaluated once (Q9). */
	public record Pay(Money total, boolean publicHoliday, String payBookRef, String payBookHash, Instant evaluatedAt) {

	}

	/** An override and what it covers (Design §15.5), with its maker-checker approval if it needs one. */
	public record Override(String reasonCode, List<String> flags, boolean recommended, @Nullable Integer rank,
			@Nullable String note, UUID requestedBy, Instant requestedAt, @Nullable UUID approvalId) {

		public Override {
			flags = List.copyOf(flags);
		}

	}

	/**
	 * How an assignment ended.
	 * @param lateWithdrawal whether it was a late withdrawal (assignment.yaml PROVIDER WITHDRAWAL)
	 */
	public record End(Instant at, String reason, @Nullable String staffReasonCode,
			@Nullable String withdrawalReasonCode, @Nullable UUID endedBy, boolean lateWithdrawal) {

		/** An end that is not a late withdrawal. */
		public End(Instant at, String reason, @Nullable String staffReasonCode, @Nullable String withdrawalReasonCode,
				@Nullable UUID endedBy) {
			this(at, reason, staffReasonCode, withdrawalReasonCode, endedBy, false);
		}

	}

	/** An assignment as stored; {@code version} is its lockVersion. */
	public record AssignmentRow(UUID id, UUID occurrenceId, UUID slotId, UUID providerId, String role, String status,
			String mode, @Nullable UUID createdBy, @Nullable Offer offer, @Nullable UUID holdId,
			@Nullable UUID commitmentId, @Nullable Response response, Pay pay, @Nullable Override override,
			@Nullable UUID replacesAssignmentId, @Nullable Integer approximateDistanceKm, @Nullable End end,
			@Nullable String note, long version, Instant createdAt) {

		public AssignmentRow withStatus(String newStatus) {
			return new AssignmentRow(this.id, this.occurrenceId, this.slotId, this.providerId, this.role, newStatus,
					this.mode, this.createdBy, this.offer, this.holdId, this.commitmentId, this.response, this.pay,
					this.override, this.replacesAssignmentId, this.approximateDistanceKm, this.end, this.note,
					this.version, this.createdAt);
		}

		public AssignmentRow withOffer(@Nullable Offer newOffer) {
			return new AssignmentRow(this.id, this.occurrenceId, this.slotId, this.providerId, this.role, this.status,
					this.mode, this.createdBy, newOffer, this.holdId, this.commitmentId, this.response, this.pay,
					this.override, this.replacesAssignmentId, this.approximateDistanceKm, this.end, this.note,
					this.version, this.createdAt);
		}

		public AssignmentRow withResponse(@Nullable Response newResponse) {
			return new AssignmentRow(this.id, this.occurrenceId, this.slotId, this.providerId, this.role, this.status,
					this.mode, this.createdBy, this.offer, this.holdId, this.commitmentId, newResponse, this.pay,
					this.override, this.replacesAssignmentId, this.approximateDistanceKm, this.end, this.note,
					this.version, this.createdAt);
		}

		public AssignmentRow withCommitment(@Nullable UUID newCommitmentId) {
			return new AssignmentRow(this.id, this.occurrenceId, this.slotId, this.providerId, this.role, this.status,
					this.mode, this.createdBy, this.offer, this.holdId, newCommitmentId, this.response, this.pay,
					this.override, this.replacesAssignmentId, this.approximateDistanceKm, this.end, this.note,
					this.version, this.createdAt);
		}

		public AssignmentRow withOverride(@Nullable Override newOverride) {
			return new AssignmentRow(this.id, this.occurrenceId, this.slotId, this.providerId, this.role, this.status,
					this.mode, this.createdBy, this.offer, this.holdId, this.commitmentId, this.response, this.pay,
					newOverride, this.replacesAssignmentId, this.approximateDistanceKm, this.end, this.note,
					this.version, this.createdAt);
		}

		public AssignmentRow withNote(@Nullable String newNote) {
			return new AssignmentRow(this.id, this.occurrenceId, this.slotId, this.providerId, this.role, this.status,
					this.mode, this.createdBy, this.offer, this.holdId, this.commitmentId, this.response, this.pay,
					this.override, this.replacesAssignmentId, this.approximateDistanceKm, this.end, newNote,
					this.version, this.createdAt);
		}

		public AssignmentRow withEnd(@Nullable End newEnd) {
			return new AssignmentRow(this.id, this.occurrenceId, this.slotId, this.providerId, this.role, this.status,
					this.mode, this.createdBy, this.offer, this.holdId, this.commitmentId, this.response, this.pay,
					this.override, this.replacesAssignmentId, this.approximateDistanceKm, newEnd, this.note,
					this.version, this.createdAt);
		}

	}

	/** Thrown when a partial unique index refuses an assignment: the slot or the provider is taken. */
	public static class SlotTakenException extends RuntimeException {

		SlotTakenException(Throwable cause) {
			super("The slot already has such an assignment, or the provider is already on the occurrence", cause);
		}

	}

	/**
	 * Inserts a new assignment, version 0, with the lines of its pay.
	 * @throws SlotTakenException if a partial unique index refuses it (one pending and one ACCEPTED
	 * per slot, one per occurrence and provider)
	 */
	public void insert(AssignmentRow row, List<PayLineRow> lines, Instant now) {
		try {
			this.jdbc.sql("""
					insert into assignments (id, market_id, occurrence_id, slot_id, provider_id, role, status, mode,
					    created_by, offered_at, window_opens_at, respond_by, sms_requested, hold_id, commitment_id,
					    response, response_channel, responded_at, response_recorded_at, response_recorded_by,
					    decline_reason_code, response_device_recorded_at, pay_total_amount, pay_total_currency,
					    pay_public_holiday, pay_book_ref,
					    pay_book_hash, pay_evaluated_at, override_reason_code, override_flags, override_recommended,
					    override_rank, override_note, override_requested_by, override_requested_at, approval_id,
					    replaces_assignment_id, approximate_distance_km, ended_at, end_reason, staff_reason_code,
					    withdrawal_reason_code, ended_by, note, version, created_at, updated_at)
					values (:id, :marketId, :occurrenceId, :slotId, :providerId, :role, :status, :mode,
					    :createdBy, :offeredAt, :windowOpensAt, :respondBy, :smsRequested, :holdId, :commitmentId,
					    :response, :responseChannel, :respondedAt, :responseRecordedAt, :responseRecordedBy,
					    :declineReasonCode, :deviceRecordedAt, :payTotalAmount, :payTotalCurrency,
					    :payPublicHoliday, :payBookRef,
					    :payBookHash, :payEvaluatedAt, :overrideReasonCode, :overrideFlags, :overrideRecommended,
					    :overrideRank, :overrideNote, :overrideRequestedBy, :overrideRequestedAt, :approvalId,
					    :replacesAssignmentId, :approximateDistanceKm, :endedAt, :endReason, :staffReasonCode,
					    :withdrawalReasonCode, :endedBy, :note, 0, :now, :now)""")
				.paramSource(params(row, now))
				.update();
		}
		catch (DataIntegrityViolationException ex) {
			if (isUniqueViolation(ex)) {
				throw new SlotTakenException(ex);
			}
			throw ex;
		}
		int position = 0;
		for (PayLineRow line : lines) {
			this.jdbc.sql("""
					insert into assignment_pay_lines (id, market_id, assignment_id, position, type, amount_amount,
					    amount_currency, paid_minutes, created_at)
					values (:id, :marketId, :assignmentId, :position, :type, :amount, :currency, :paidMinutes, :now)""")
				.param("id", UuidV7.next())
				.param("marketId", MarketScope.require())
				.param("assignmentId", row.id())
				.param("position", position++)
				.param("type", line.type())
				.param("amount", line.amount().amount())
				.param("currency", line.amount().currency())
				.param("paidMinutes", line.paidMinutes())
				.param("now", at(now))
				.update();
		}
	}

	/**
	 * Writes the changeable columns of an assignment, if its version is still {@code row.version()},
	 * and returns it with the next version.
	 * @throws OptimisticLockingFailureException if another transaction changed it first
	 * @throws SlotTakenException if a partial unique index refuses the new status
	 */
	public AssignmentRow update(AssignmentRow row, Instant now) {
		int updated;
		try {
			updated = this.jdbc.sql("""
					update assignments set status = :status, offered_at = :offeredAt, window_opens_at = :windowOpensAt,
					    respond_by = :respondBy, sms_requested = :smsRequested, hold_id = :holdId,
					    commitment_id = :commitmentId, response = :response, response_channel = :responseChannel,
					    responded_at = :respondedAt, response_recorded_at = :responseRecordedAt,
					    response_recorded_by = :responseRecordedBy, decline_reason_code = :declineReasonCode,
					    response_device_recorded_at = :deviceRecordedAt, override_reason_code = :overrideReasonCode,
					    override_flags = :overrideFlags,
					    override_recommended = :overrideRecommended, override_rank = :overrideRank,
					    override_note = :overrideNote, override_requested_by = :overrideRequestedBy,
					    override_requested_at = :overrideRequestedAt, approval_id = :approvalId, ended_at = :endedAt,
					    end_reason = :endReason, staff_reason_code = :staffReasonCode,
					    withdrawal_reason_code = :withdrawalReasonCode, ended_by = :endedBy,
					    late_withdrawal = :lateWithdrawal, note = :note, version = version + 1, updated_at = :now
					where market_id = :marketId and id = :id and version = :version""")
				.paramSource(params(row, now))
				.update();
		}
		catch (DataIntegrityViolationException ex) {
			if (isUniqueViolation(ex)) {
				throw new SlotTakenException(ex);
			}
			throw ex;
		}
		if (updated != 1) {
			throw new OptimisticLockingFailureException("Assignment " + row.id() + " changed meanwhile");
		}
		return new AssignmentRow(row.id(), row.occurrenceId(), row.slotId(), row.providerId(), row.role(),
				row.status(), row.mode(), row.createdBy(), row.offer(), row.holdId(), row.commitmentId(),
				row.response(), row.pay(), row.override(), row.replacesAssignmentId(), row.approximateDistanceKm(),
				row.end(), row.note(), row.version() + 1, row.createdAt());
	}

	/** The provider's late withdrawals in the current market (their reliability record). */
	public long countLateWithdrawals(UUID providerId) {
		return this.jdbc.sql("""
				select count(*) from assignments
				where market_id = :marketId and provider_id = :providerId and late_withdrawal""")
			.param("marketId", MarketScope.require())
			.param("providerId", providerId)
			.query(Long.class)
			.single();
	}

	public Optional<AssignmentRow> find(UUID id) {
		return this.jdbc.sql("select " + COLUMNS + " from assignments where market_id = :marketId and id = :id")
			.param("marketId", MarketScope.require())
			.param("id", id)
			.query(AssignmentQueries::row)
			.optional();
	}

	/** Locks the assignment's row (lock-order step 2) and reads it as it is now. */
	public Optional<AssignmentRow> lock(UUID id) {
		return this.jdbc
			.sql("select " + COLUMNS + " from assignments where market_id = :marketId and id = :id for update")
			.param("marketId", MarketScope.require())
			.param("id", id)
			.query(AssignmentQueries::row)
			.optional();
	}

	/** Every assignment of an occurrence, latest first. */
	public List<AssignmentRow> forOccurrence(UUID occurrenceId) {
		return this.jdbc.sql("select " + COLUMNS + """
				 from assignments where market_id = :marketId and occurrence_id = :occurrenceId
				order by created_at desc, id desc""")
			.param("marketId", MarketScope.require())
			.param("occurrenceId", occurrenceId)
			.query(AssignmentQueries::row)
			.list();
	}

	/**
	 * A provider's assignments in the given statuses, latest first: their open offers or their jobs.
	 * A provider has few of either at a time.
	 */
	public List<AssignmentRow> forProvider(UUID providerId, Collection<String> statuses) {
		return this.jdbc.sql("select " + COLUMNS + """
				 from assignments where market_id = :marketId and provider_id = :providerId and status in (:statuses)
				order by created_at desc, id desc""")
			.param("marketId", MarketScope.require())
			.param("providerId", providerId)
			.param("statuses", List.copyOf(statuses))
			.query(AssignmentQueries::row)
			.list();
	}

	/**
	 * The assignments in the given statuses of an agreement's occurrences, latest first: those of the
	 * occurrences that have a staffing record, which every occurrence with an assignment has.
	 */
	public List<AssignmentRow> forAgreement(UUID agreementId, Collection<String> statuses) {
		return this.jdbc.sql("select " + COLUMNS + """
				 from assignments where market_id = :marketId and status in (:statuses) and occurrence_id in (
				    select id from assignment_staffing_records where market_id = :marketId and agreement_id = :agreementId)
				order by created_at desc, id desc""")
			.param("marketId", MarketScope.require())
			.param("agreementId", agreementId)
			.param("statuses", List.copyOf(statuses))
			.query(AssignmentQueries::row)
			.list();
	}

	/** The assignment that replaces this one, if any, latest first. */
	public Optional<UUID> replacedBy(UUID assignmentId) {
		return this.jdbc.sql("""
				select id from assignments where market_id = :marketId and replaces_assignment_id = :id
				order by created_at desc, id desc limit 1""")
			.param("marketId", MarketScope.require())
			.param("id", assignmentId)
			.query(UUID.class)
			.optional();
	}

	public List<PayLineRow> payLines(UUID assignmentId) {
		return this.jdbc.sql("""
				select type, amount_amount, amount_currency, paid_minutes from assignment_pay_lines
				where market_id = :marketId and assignment_id = :id order by position""")
			.param("marketId", MarketScope.require())
			.param("id", assignmentId)
			.query((rs, n) -> new PayLineRow(rs.getString("type"),
					Money.of(rs.getBigDecimal("amount_amount"), rs.getString("amount_currency")),
					(Integer) rs.getObject("paid_minutes")))
			.list();
	}

	/** Every column's parameter, for the insert and the update. */
	private static MapSqlParameterSource params(AssignmentRow row, Instant now) {
		MapSqlParameterSource params = new MapSqlParameterSource();
		params.addValue("marketId", MarketScope.require());
		params.addValue("id", row.id());
		params.addValue("version", row.version());
		params.addValue("occurrenceId", row.occurrenceId());
		params.addValue("slotId", row.slotId());
		params.addValue("providerId", row.providerId());
		params.addValue("role", row.role());
		params.addValue("mode", row.mode());
		params.addValue("createdBy", row.createdBy());
		params.addValue("payTotalAmount", row.pay().total().amount());
		params.addValue("payTotalCurrency", row.pay().total().currency());
		params.addValue("payPublicHoliday", row.pay().publicHoliday());
		params.addValue("payBookRef", row.pay().payBookRef());
		params.addValue("payBookHash", row.pay().payBookHash());
		params.addValue("payEvaluatedAt", at(row.pay().evaluatedAt()));
		params.addValue("replacesAssignmentId", row.replacesAssignmentId());
		params.addValue("approximateDistanceKm", row.approximateDistanceKm());
		params.addValue("note", row.note());
		Offer offer = row.offer();
		Response response = row.response();
		Override override = row.override();
		End end = row.end();
		params.addValue("status", row.status());
		params.addValue("offeredAt", (offer != null) ? at(offer.offeredAt()) : null);
		params.addValue("windowOpensAt", (offer != null) ? at(offer.windowOpensAt()) : null);
		params.addValue("respondBy", (offer != null) ? at(offer.respondBy()) : null);
		params.addValue("smsRequested", offer != null && offer.smsRequested());
		params.addValue("holdId", row.holdId());
		params.addValue("commitmentId", row.commitmentId());
		params.addValue("response", (response != null) ? response.response() : null);
		params.addValue("responseChannel", (response != null) ? response.channel() : null);
		params.addValue("respondedAt", (response != null) ? at(response.respondedAt()) : null);
		params.addValue("responseRecordedAt", (response != null) ? at(response.recordedAt()) : null);
		params.addValue("responseRecordedBy", (response != null) ? response.recordedBy() : null);
		params.addValue("declineReasonCode", (response != null) ? response.declineReasonCode() : null);
		params.addValue("deviceRecordedAt",
				(response != null && response.deviceRecordedAt() != null) ? at(response.deviceRecordedAt()) : null);
		params.addValue("overrideReasonCode", (override != null) ? override.reasonCode() : null);
		params.addValue("overrideFlags", (override != null) ? String.join(",", override.flags()) : null);
		params.addValue("overrideRecommended", (override != null) ? override.recommended() : null);
		params.addValue("overrideRank", (override != null) ? override.rank() : null);
		params.addValue("overrideNote", (override != null) ? override.note() : null);
		params.addValue("overrideRequestedBy", (override != null) ? override.requestedBy() : null);
		params.addValue("overrideRequestedAt", (override != null) ? at(override.requestedAt()) : null);
		params.addValue("approvalId", (override != null) ? override.approvalId() : null);
		params.addValue("endedAt", (end != null) ? at(end.at()) : null);
		params.addValue("endReason", (end != null) ? end.reason() : null);
		params.addValue("staffReasonCode", (end != null) ? end.staffReasonCode() : null);
		params.addValue("withdrawalReasonCode", (end != null) ? end.withdrawalReasonCode() : null);
		params.addValue("endedBy", (end != null) ? end.endedBy() : null);
		params.addValue("lateWithdrawal", end != null && end.lateWithdrawal());
		params.addValue("now", at(now));
		return params;
	}

	private static AssignmentRow row(ResultSet rs, int rowNumber) throws SQLException {
		Instant offeredAt = nullableInstant(rs, "offered_at");
		Offer offer = (offeredAt == null) ? null
				: new Offer(offeredAt, instant(rs, "window_opens_at"), instant(rs, "respond_by"),
						rs.getBoolean("sms_requested"));
		String responseCode = rs.getString("response");
		Response response = (responseCode == null) ? null
				: new Response(responseCode, rs.getString("response_channel"), instant(rs, "responded_at"),
						instant(rs, "response_recorded_at"), rs.getObject("response_recorded_by", UUID.class),
						rs.getString("decline_reason_code"), nullableInstant(rs, "response_device_recorded_at"));
		BigDecimal total = rs.getBigDecimal("pay_total_amount");
		Pay pay = new Pay(Money.of(total, rs.getString("pay_total_currency")), rs.getBoolean("pay_public_holiday"),
				rs.getString("pay_book_ref"), rs.getString("pay_book_hash"), instant(rs, "pay_evaluated_at"));
		String overrideReason = rs.getString("override_reason_code");
		Override override = null;
		if (overrideReason != null) {
			String flags = rs.getString("override_flags");
			override = new Override(overrideReason,
					(flags == null || flags.isEmpty()) ? List.of() : new ArrayList<>(Arrays.asList(flags.split(","))),
					rs.getBoolean("override_recommended"), (Integer) rs.getObject("override_rank"),
					rs.getString("override_note"), rs.getObject("override_requested_by", UUID.class),
					instant(rs, "override_requested_at"), rs.getObject("approval_id", UUID.class));
		}
		Instant endedAt = nullableInstant(rs, "ended_at");
		End end = (endedAt == null) ? null
				: new End(endedAt, rs.getString("end_reason"), rs.getString("staff_reason_code"),
						rs.getString("withdrawal_reason_code"), rs.getObject("ended_by", UUID.class),
						rs.getBoolean("late_withdrawal"));
		return new AssignmentRow(rs.getObject("id", UUID.class), rs.getObject("occurrence_id", UUID.class),
				rs.getObject("slot_id", UUID.class), rs.getObject("provider_id", UUID.class), rs.getString("role"),
				rs.getString("status"), rs.getString("mode"), rs.getObject("created_by", UUID.class), offer,
				rs.getObject("hold_id", UUID.class), rs.getObject("commitment_id", UUID.class), response, pay,
				override, rs.getObject("replaces_assignment_id", UUID.class),
				(Integer) rs.getObject("approximate_distance_km"), end, rs.getString("note"), rs.getLong("version"),
				instant(rs, "created_at"));
	}

	private static boolean isUniqueViolation(Throwable failure) {
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof SQLException sql && "23505".equals(sql.getSQLState())) {
				return true;
			}
		}
		return false;
	}

}
