package com.homeservice.api.billing.web;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.homeservice.api.billing.CreatedPaymentLink;
import com.homeservice.api.billing.PaymentLinkOrigin;
import com.homeservice.api.billing.PaymentLinkRevocationReason;
import com.homeservice.api.billing.PaymentLinkService;
import com.homeservice.api.billing.PaymentLinkStatus;
import com.homeservice.api.billing.PaymentLinkView;
import com.homeservice.api.identity.AuthenticatedUser;
import com.homeservice.api.identity.CurrentUser;
import com.homeservice.api.identity.MarketPermissions;
import com.homeservice.api.identity.Permission;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Staff create, list and revoke an invoice's payment links in the market of the {@code X-Market}
 * header (contract {@code listAdminInvoicePaymentLinks}, {@code createAdminInvoicePaymentLink},
 * {@code revokeAdminPaymentLink}). No response holds a token or a URL, except the creating answer's
 * {@code url}, once.
 * <p>
 * OPEN-QUESTION (P1.D0-C, https://github.com/zekariass/home-service/pull/57, Q1): which roles hold
 * these permissions is open; the codes are the contract's proposal.
 */
@RestController
class AdminPaymentLinkController {

	/** Reading an invoice's payment links (never their tokens or URLs). */
	static final Permission VIEW_PAYMENT_LINKS = Permission.of("billing.view-payment-links");

	/** Creating and revoking payment links; needs {@link #VIEW_PAYMENT_LINKS} as well. */
	static final Permission MANAGE_PAYMENT_LINKS = Permission.of("billing.manage-payment-links");

	private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[A-Za-z0-9-]{16,64}");

	private final PaymentLinkService links;

	private final MarketPermissions permissions;

	AdminPaymentLinkController(PaymentLinkService links, MarketPermissions permissions) {
		this.links = links;
		this.permissions = permissions;
	}

	@GetMapping("/api/v1/admin/invoices/{invoiceId}/payment-links")
	AdminPaymentLinkListResponse listLinks(@PathVariable UUID invoiceId) {
		requireStaff(false);
		return new AdminPaymentLinkListResponse(
				this.links.linksOf(invoiceId).stream().map(AdminPaymentLinkResponse::from).toList());
	}

	@PostMapping("/api/v1/admin/invoices/{invoiceId}/payment-links")
	@ResponseStatus(HttpStatus.CREATED)
	AdminCreatedPaymentLinkResponse createLink(@PathVariable UUID invoiceId,
			@RequestHeader("Idempotency-Key") String idempotencyKey) {
		AuthenticatedUser staff = requireStaff(true);
		if (!IDEMPOTENCY_KEY.matcher(idempotencyKey).matches()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The Idempotency-Key header is not valid.");
		}
		CreatedPaymentLink created = this.links.create(invoiceId, staff.id(), idempotencyKey);
		return new AdminCreatedPaymentLinkResponse(AdminPaymentLinkResponse.from(created.link()),
				(created.url() != null) ? created.url().toString() : null);
	}

	@PostMapping("/api/v1/admin/payment-links/{linkId}/revocation")
	AdminPaymentLinkResponse revokeLink(@PathVariable UUID linkId,
			@Valid @RequestBody AdminPaymentLinkRevocationInput input) {
		AuthenticatedUser staff = requireStaff(true);
		return AdminPaymentLinkResponse
			.from(this.links.revoke(linkId, input.lockVersion(), input.reason(), staff.id()));
	}

	/**
	 * Customers and providers are refused first (403); staff must name a market and hold the
	 * permissions in it. A manage permission never implies the view permission.
	 */
	private AuthenticatedUser requireStaff(boolean manage) {
		AuthenticatedUser staff = CurrentUser.requireStaff();
		if (MarketScope.current().isEmpty()) {
			throw new MarketHeaderRequiredException();
		}
		this.permissions.require(VIEW_PAYMENT_LINKS);
		if (manage) {
			this.permissions.require(MANAGE_PAYMENT_LINKS);
		}
		return staff;
	}

	/** Contract schema {@code AdminPaymentLink}: never its token or URL. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminPaymentLinkResponse(UUID id, UUID invoiceId, PaymentLinkStatus status, PaymentLinkOrigin origin,
			@Nullable UUID createdByStaffUserId, Instant createdAt, Instant expiresAt, @Nullable Instant lastOpenedAt,
			@Nullable Instant revokedAt, @Nullable PaymentLinkRevocationReason revocationReason, long lockVersion) {

		static AdminPaymentLinkResponse from(PaymentLinkView link) {
			return new AdminPaymentLinkResponse(link.id(), link.invoiceId(), link.status(), link.origin(),
					link.createdByStaffUserId(), link.createdAt(), link.expiresAt(), link.lastOpenedAt(),
					link.revokedAt(), link.revocationReason(), link.version());
		}

	}

	/** Contract schema {@code AdminPaymentLinkList}. */
	record AdminPaymentLinkListResponse(List<AdminPaymentLinkResponse> items) {

	}

	/** Contract schema {@code AdminCreatedPaymentLink}: {@code url} in the creating answer only. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminCreatedPaymentLinkResponse(AdminPaymentLinkResponse link, @Nullable String url) {

		@Override
		public String toString() {
			return "AdminCreatedPaymentLinkResponse[link=" + this.link.id() + "]";
		}

	}

	/** Contract schema {@code AdminPaymentLinkRevocationInput}. */
	record AdminPaymentLinkRevocationInput(@NotNull Long lockVersion, @NotNull PaymentLinkRevocationReason reason) {

	}

}
