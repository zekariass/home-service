package com.homeservice.api.provider.web;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.provider.FileDeclaration;
import com.homeservice.api.provider.ProviderDocumentKind;
import com.homeservice.api.provider.ProviderDocumentService;
import com.homeservice.api.provider.ProviderDocumentStatus;
import com.homeservice.api.provider.web.ProviderRequests.DocumentRejectionInput;
import com.homeservice.api.provider.web.ProviderRequests.DocumentVerificationInput;
import com.homeservice.api.provider.web.ProviderRequests.FileUploadRequest;
import com.homeservice.api.provider.web.ProviderRequests.LockVersionInput;
import com.homeservice.api.provider.web.ProviderRequests.ProviderActionReason;
import com.homeservice.api.provider.web.ProviderResponses.AdminProviderDocumentPageResponse;
import com.homeservice.api.provider.web.ProviderResponses.AdminProviderDocumentResponse;
import com.homeservice.api.provider.web.ProviderResponses.FileUploadResponse;
import com.homeservice.api.provider.web.StaffAccess.Caller;

/**
 * Staff operations on provider documents in the market of the {@code X-Market} header: the review
 * and expiry queues, uploads, and the review itself (contract {@code provider.yaml}, P1.B1). Which
 * permissions an operation needs depends on the document's kind, so the service checks them; a
 * vetting document is not found without {@code provider.view-vetting-details}.
 */
@RestController
@RequestMapping("/api/v1/admin/provider-documents")
class AdminProviderDocumentController {

	/** The upload types of provider.yaml UploadContentType. */
	static final Set<String> CONTENT_TYPES = Set.of("image/jpeg", "image/png", "application/pdf");

	private final ProviderDocumentService documents;

	private final StaffAccess staff;

	AdminProviderDocumentController(ProviderDocumentService documents, StaffAccess staff) {
		this.documents = documents;
		this.staff = staff;
	}

	@GetMapping
	AdminProviderDocumentPageResponse listAdminProviderDocuments(
			@RequestParam(required = false) @Nullable List<ProviderDocumentStatus> status,
			@RequestParam(required = false) @Nullable ProviderDocumentKind kind,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Nullable LocalDate expiresBefore,
			@RequestParam(required = false) @Nullable Integer limit,
			@RequestParam(required = false) @Nullable String cursor, HttpServletResponse response) {
		Caller caller = this.staff.require(StaffAccess.VIEW_PROVIDERS);
		return AdminProviderController.noStore(response,
				AdminProviderDocumentPageResponse.from(this.documents.queue(status, kind, expiresBefore, cursor,
						AdminProviderController.limit(limit), caller.access(), caller.actor())));
	}

	@GetMapping("/{documentId}")
	AdminProviderDocumentResponse getAdminProviderDocument(@PathVariable UUID documentId, HttpServletResponse response) {
		Caller caller = this.staff.require(StaffAccess.VIEW_PROVIDERS);
		return AdminProviderController.noStore(response,
				AdminProviderDocumentResponse.from(this.documents.get(documentId, caller.access(), caller.actor())));
	}

	@PostMapping("/{documentId}/files")
	@ResponseStatus(HttpStatus.CREATED)
	FileUploadResponse requestProviderDocumentFileUpload(@PathVariable UUID documentId,
			@Valid @RequestBody FileUploadRequest body, HttpServletResponse response) {
		Caller caller = this.staff.requireAny(StaffAccess.MANAGE_PIPELINE, StaffAccess.MANAGE_VETTING);
		if (!CONTENT_TYPES.contains(body.contentType())) {
			throw new InvalidProviderRequestException("contentType is not an upload type");
		}
		return AdminProviderController.noStore(response,
				FileUploadResponse.from(this.documents.requestUpload(documentId,
						new FileDeclaration(body.contentType(), body.sizeBytes(), body.sha256()), caller.actor(),
						caller.access())));
	}

	@PostMapping("/{documentId}/files/{fileId}/completion")
	AdminProviderDocumentResponse completeProviderDocumentFileUpload(@PathVariable UUID documentId,
			@PathVariable UUID fileId, HttpServletResponse response) {
		Caller caller = this.staff.requireAny(StaffAccess.MANAGE_PIPELINE, StaffAccess.MANAGE_VETTING);
		return AdminProviderController.noStore(response,
				AdminProviderDocumentResponse
					.from(this.documents.completeUpload(documentId, fileId, caller.actor(), caller.access())));
	}

	@PostMapping("/{documentId}/submission")
	AdminProviderDocumentResponse submitProviderDocument(@PathVariable UUID documentId,
			@Valid @RequestBody LockVersionInput body, HttpServletResponse response) {
		Caller caller = this.staff.requireAny(StaffAccess.MANAGE_PIPELINE, StaffAccess.MANAGE_VETTING);
		return AdminProviderController.noStore(response,
				AdminProviderDocumentResponse
					.from(this.documents.submit(documentId, body.lockVersion(), caller.actor(), caller.access())));
	}

	@PostMapping("/{documentId}/verification")
	AdminProviderDocumentResponse verifyProviderDocument(@PathVariable UUID documentId,
			@Valid @RequestBody DocumentVerificationInput body, HttpServletResponse response) {
		Caller caller = this.staff.requireAny(StaffAccess.MANAGE_PIPELINE, StaffAccess.MANAGE_VETTING);
		return AdminProviderController.noStore(response,
				AdminProviderDocumentResponse.from(this.documents.verify(documentId, body.lockVersion(),
						body.issuedOn(), body.expiresOn(), body.note(), caller.actor(), caller.access())));
	}

	@PostMapping("/{documentId}/rejection")
	AdminProviderDocumentResponse rejectProviderDocument(@PathVariable UUID documentId,
			@Valid @RequestBody DocumentRejectionInput body, HttpServletResponse response) {
		Caller caller = this.staff.requireAny(StaffAccess.MANAGE_PIPELINE, StaffAccess.MANAGE_VETTING);
		return AdminProviderController.noStore(response,
				AdminProviderDocumentResponse.from(this.documents.reject(documentId, body.lockVersion(), body.reason(),
						body.messageToProvider(), caller.actor(), caller.access())));
	}

	@PostMapping("/{documentId}/withdrawal")
	AdminProviderDocumentResponse withdrawProviderDocument(@PathVariable UUID documentId,
			@Valid @RequestBody ProviderActionReason body, HttpServletResponse response) {
		Caller caller = this.staff.requireAny(StaffAccess.MANAGE_PIPELINE, StaffAccess.MANAGE_VETTING);
		return AdminProviderController.noStore(response,
				AdminProviderDocumentResponse.from(this.documents.withdraw(documentId, body.lockVersion(),
						body.reason(), caller.actor(), caller.access())));
	}

	@PostMapping("/{documentId}/revocation")
	AdminProviderDocumentResponse revokeProviderDocument(@PathVariable UUID documentId,
			@Valid @RequestBody ProviderActionReason body, HttpServletResponse response) {
		Caller caller = this.staff.requireAny(StaffAccess.MANAGE_PIPELINE, StaffAccess.MANAGE_VETTING);
		return AdminProviderController.noStore(response,
				AdminProviderDocumentResponse.from(this.documents.revoke(documentId, body.lockVersion(), body.reason(),
						caller.actor(), caller.access())));
	}

}
