package com.homeservice.api.billing.web;

import java.util.List;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.billing.InvoiceDocument;
import com.homeservice.api.billing.InvoiceService;
import com.homeservice.api.billing.InvoiceView;
import com.homeservice.api.billing.web.InvoiceResponses.InvoiceListResponse;
import com.homeservice.api.billing.web.InvoiceResponses.InvoiceResponse;
import com.homeservice.api.billing.web.InvoiceResponses.InvoiceSummaryResponse;
import com.homeservice.api.identity.CurrentUser;
import com.homeservice.api.identity.MarketPermissions;
import com.homeservice.api.identity.Permission;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinitions;

/**
 * Staff read invoices in the market of the {@code X-Market} header (contract {@code billing.yaml}).
 * Under {@code /api/v1/admin/}: staff-console operations on resources customers also access have
 * their own paths and schemas; customers' own invoice reads will be {@code /api/v1/invoices}.
 */
@RestController
@RequestMapping("/api/v1/admin/invoices")
class AdminInvoiceController {

	/** Reading invoices, their credit notes and payments. */
	static final Permission VIEW_INVOICES = Permission.of("billing.view-invoices");

	private final InvoiceService invoices;

	private final MarketPermissions permissions;

	private final CurrencyDefinitions currencies;

	AdminInvoiceController(InvoiceService invoices, MarketPermissions permissions, CurrencyDefinitions currencies) {
		this.invoices = invoices;
		this.permissions = permissions;
		this.currencies = currencies;
	}

	@GetMapping("/{invoiceId}")
	InvoiceResponse getInvoice(@PathVariable UUID invoiceId) {
		requireViewer();
		InvoiceDocument document = this.invoices.document(invoiceId);
		InvoiceView invoice = document.invoice();
		return InvoiceResponse.from(invoice, document.creditNotes(), document.payments(),
				this.currencies.require(invoice.currency()));
	}

	@GetMapping
	InvoiceListResponse listInvoices(@RequestParam UUID agreementId) {
		requireViewer();
		List<InvoiceSummaryResponse> items = this.invoices.findByAgreement(agreementId)
			.stream()
			.map(invoice -> InvoiceSummaryResponse.from(invoice, this.currencies.require(invoice.currency())))
			.toList();
		return new InvoiceListResponse(items);
	}

	/**
	 * Customers and providers are refused first (403), so they never learn about other people's
	 * invoices; staff must name a market and hold the permission in it.
	 * <p>
	 * Customers reading their own invoices come with the customer app and website (follow-up).
	 */
	private void requireViewer() {
		CurrentUser.requireStaff();
		if (MarketScope.current().isEmpty()) {
			throw new MarketHeaderRequiredException();
		}
		this.permissions.require(VIEW_INVOICES);
	}

}
