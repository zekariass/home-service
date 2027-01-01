package com.homeservice.api.billing;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.homeservice.api.communications.RecordRef;
import com.homeservice.api.communications.TimelineSource;
import com.homeservice.api.identity.MarketPermissions;
import com.homeservice.api.identity.Permission;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Billing's records on timelines (communications.yaml THE TIMELINE): invoices, payment intents and
 * attempts, which staff see with {@code billing.view-invoices}, and payment links, with
 * {@code billing.view-payment-links}. An agreement's related records are its invoices and their
 * payments; an invoice's, its payment intents, their attempts and its payment links. JDBC, so every
 * query names the current market. Amounts never leave this module: the timeline shows only statuses.
 */
@Component
class BillingTimelineSource implements TimelineSource {

	static final String VIEW_INVOICES = "billing.view-invoices";

	static final String VIEW_PAYMENT_LINKS = "billing.view-payment-links";

	static final String SCHEDULING_AGREEMENT = "scheduling.agreement";

	/** The payments of the invoices in {@code invoices} (a subquery naming :marketId). */
	private static final String PAYMENTS_OF = """
			select 'billing.payment-intent' as record_type, pi.intent_id as id from payment_intent_invoices pi
			where pi.market_id = :marketId and pi.invoice_id in (%1$s)
			union all
			select 'billing.payment-attempt', a.id from payment_attempts a
			where a.market_id = :marketId and a.intent_id in (select pi.intent_id from payment_intent_invoices pi
			    where pi.market_id = :marketId and pi.invoice_id in (%1$s))
			union all
			select 'billing.payment-link', l.id from payment_links l
			where l.market_id = :marketId and l.invoice_id in (%1$s)""";

	private final JdbcClient jdbc;

	private final MarketPermissions permissions;

	BillingTimelineSource(JdbcClient jdbc, MarketPermissions permissions) {
		this.jdbc = jdbc;
		this.permissions = permissions;
	}

	@Override
	public boolean canView(RecordRef record, UUID staffUserId) {
		String table = switch (record.recordType()) {
			case BillingRecords.INVOICE -> "invoices";
			case PaymentRecords.PAYMENT_INTENT -> "payment_intents";
			case PaymentRecords.PAYMENT_ATTEMPT -> "payment_attempts";
			case PaymentRecords.PAYMENT_LINK -> "payment_links";
			default -> null;
		};
		if (table == null) {
			return false;
		}
		String permission = record.recordType().equals(PaymentRecords.PAYMENT_LINK) ? VIEW_PAYMENT_LINKS
				: VIEW_INVOICES;
		return this.permissions.staffUserHas(staffUserId, Permission.of(permission))
				&& this.jdbc.sql("select count(*) from " + table + " where market_id = :marketId and id = :id")
					.param("marketId", MarketScope.require())
					.param("id", record.recordId())
					.query(Long.class)
					.single() > 0;
	}

	@Override
	public List<RecordRef> relatedRecords(RecordRef record, int limit) {
		String sql = switch (record.recordType()) {
			case SCHEDULING_AGREEMENT -> {
				String invoices = "select i.id from invoices i where i.market_id = :marketId and i.agreement_id = :id";
				yield "select 'billing.invoice' as record_type, i.id from invoices i"
						+ " where i.market_id = :marketId and i.agreement_id = :id union all "
						+ PAYMENTS_OF.formatted(invoices) + " order by id desc limit :limit";
			}
			case BillingRecords.INVOICE -> PAYMENTS_OF.formatted(":id") + " order by id desc limit :limit";
			default -> null;
		};
		if (sql == null) {
			return List.of();
		}
		return this.jdbc.sql(sql)
			.param("marketId", MarketScope.require())
			.param("id", record.recordId())
			.param("limit", limit)
			.query((row, n) -> RecordRef.of(row.getString("record_type"), row.getObject("id", UUID.class)))
			.list()
			.stream()
			.distinct()
			.toList();
	}

}
