package com.homeservice.api.provider.web;

import java.util.Optional;
import java.util.UUID;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.identity.AuthenticatedUser;
import com.homeservice.api.identity.CurrentUser;
import com.homeservice.api.identity.PrincipalType;
import com.homeservice.api.provider.FileDeclaration;
import com.homeservice.api.provider.NewProviderDocument;
import com.homeservice.api.provider.OwnProfileChanges;
import com.homeservice.api.provider.ProviderDocumentKind;
import com.homeservice.api.provider.ProviderSelfService;
import com.homeservice.api.provider.web.AvailabilityRequests.AvailabilityExceptionInput;
import com.homeservice.api.provider.web.AvailabilityRequests.LeaveRequestInput;
import com.homeservice.api.provider.web.AvailabilityRequests.MyProviderProfileChanges;
import com.homeservice.api.provider.web.AvailabilityRequests.WeeklyPatternInput;
import com.homeservice.api.provider.web.AvailabilityResponses.MyLeaveRequestPageResponse;
import com.homeservice.api.provider.web.AvailabilityResponses.MyLeaveRequestResponse;
import com.homeservice.api.provider.web.AvailabilityResponses.MyProviderAvailabilityResponse;
import com.homeservice.api.provider.web.AvailabilityResponses.MyProviderDocumentListResponse;
import com.homeservice.api.provider.web.AvailabilityResponses.MyProviderDocumentResponse;
import com.homeservice.api.provider.web.AvailabilityResponses.MyProviderProfileResponse;
import com.homeservice.api.provider.web.ProviderRequests.FileUploadRequest;
import com.homeservice.api.provider.web.ProviderRequests.GeoPointInput;
import com.homeservice.api.provider.web.ProviderRequests.LockVersionInput;
import com.homeservice.api.provider.web.ProviderRequests.ProviderDocumentInput;
import com.homeservice.api.provider.web.ProviderResponses.FileUploadResponse;

/**
 * The provider app's operations on the signed-in provider's own record (contract
 * {@code provider.yaml}, P1.B1b): the profile, documents, availability and leave. Providers only:
 * a customer or staff token is answered with 403. The record is the one linked to the signed-in
 * account ({@code providers.account_id}); the market is the account's, entered by the identity
 * module's market filter.
 */
@RestController
@RequestMapping("/api/v1/provider")
class MyProviderController {

	private final ProviderSelfService self;

	MyProviderController(ProviderSelfService self) {
		this.self = self;
	}

	/** The signed-in provider's account ID. */
	private static UUID account() {
		AuthenticatedUser user = CurrentUser.require();
		if (user.type() != PrincipalType.PROVIDER) {
			throw new AccessNotPermittedException();
		}
		return user.id();
	}

	// Profile

	@GetMapping("/profile")
	MyProviderProfileResponse getMyProviderProfile(HttpServletResponse response) {
		return AdminProviderController.noStore(response, MyProviderProfileResponse.from(this.self.profile(account())));
	}

	@PatchMapping("/profile")
	MyProviderProfileResponse updateMyProviderProfile(@Valid @RequestBody MyProviderProfileChanges body,
			HttpServletResponse response) {
		UUID account = account();
		if ((body.languages() != null && body.languages().isEmpty())
				|| (body.appliedCategoryCodes() != null && body.appliedCategoryCodes().isEmpty())) {
			throw new InvalidProviderRequestException("languages and appliedCategoryCodes need at least one item");
		}
		Optional<Integer> years = body.yearsOfExperience();
		if (years != null && years.isPresent() && (years.get() < 0 || years.get() > 70)) {
			throw new InvalidProviderRequestException("yearsOfExperience is 0 to 70");
		}
		Optional<GeoPointInput> home = body.homeLocation();
		if (home != null && home.isPresent() && (home.get().latitude() == null || home.get().longitude() == null)) {
			throw new InvalidProviderRequestException("homeLocation needs latitude and longitude");
		}
		OwnProfileChanges changes = new OwnProfileChanges(body.lockVersion(), body.fullName(), body.firstName(),
				body.languages(), years, body.appliedCategoryCodes(), body.preferredZoneIds(),
				(home == null) ? null : home.map(GeoPointInput::point));
		return AdminProviderController.noStore(response,
				MyProviderProfileResponse.from(this.self.updateProfile(account, changes)));
	}

	// Documents

	@GetMapping("/documents")
	MyProviderDocumentListResponse listMyProviderDocuments() {
		return MyProviderDocumentListResponse.from(this.self.documents(account()));
	}

	@PostMapping("/documents")
	@ResponseStatus(HttpStatus.CREATED)
	MyProviderDocumentResponse createMyProviderDocument(@Valid @RequestBody ProviderDocumentInput body) {
		UUID account = account();
		boolean identity = body.kind() == ProviderDocumentKind.IDENTITY_DOCUMENT;
		if (identity != (body.idTypeCode() != null)) {
			throw new InvalidProviderRequestException("idTypeCode is required for, and only for, identity documents");
		}
		return MyProviderDocumentResponse.from(this.self.createDocument(account, new NewProviderDocument(body.kind(),
				body.idTypeCode(), body.documentNumber(), body.issuedOn(), body.expiresOn())));
	}

	@PostMapping("/documents/{documentId}/files")
	@ResponseStatus(HttpStatus.CREATED)
	FileUploadResponse requestMyProviderDocumentFileUpload(@PathVariable UUID documentId,
			@Valid @RequestBody FileUploadRequest body, HttpServletResponse response) {
		UUID account = account();
		if (!AdminProviderDocumentController.CONTENT_TYPES.contains(body.contentType())) {
			throw new InvalidProviderRequestException("contentType is not an upload type");
		}
		return AdminProviderController.noStore(response, FileUploadResponse.from(this.self.requestDocumentUpload(
				account, documentId, new FileDeclaration(body.contentType(), body.sizeBytes(), body.sha256()))));
	}

	@PostMapping("/documents/{documentId}/files/{fileId}/completion")
	MyProviderDocumentResponse completeMyProviderDocumentFileUpload(@PathVariable UUID documentId,
			@PathVariable UUID fileId) {
		return MyProviderDocumentResponse.from(this.self.completeDocumentUpload(account(), documentId, fileId));
	}

	@PostMapping("/documents/{documentId}/submission")
	MyProviderDocumentResponse submitMyProviderDocument(@PathVariable UUID documentId,
			@Valid @RequestBody LockVersionInput body) {
		return MyProviderDocumentResponse.from(this.self.submitDocument(account(), documentId, body.lockVersion()));
	}

	@PostMapping("/documents/{documentId}/withdrawal")
	MyProviderDocumentResponse withdrawMyProviderDocument(@PathVariable UUID documentId,
			@Valid @RequestBody LockVersionInput body) {
		return MyProviderDocumentResponse.from(this.self.withdrawDocument(account(), documentId, body.lockVersion()));
	}

	// Availability

	@GetMapping("/availability")
	MyProviderAvailabilityResponse getMyProviderAvailability() {
		return MyProviderAvailabilityResponse.from(this.self.availability(account()));
	}

	@PutMapping("/availability/weekly-pattern")
	MyProviderAvailabilityResponse replaceMyWeeklyAvailability(@Valid @RequestBody WeeklyPatternInput body) {
		UUID account = account();
		return MyProviderAvailabilityResponse
			.from(this.self.replaceWeeklyPattern(account, body.lockVersion(), body.weeklySlots()));
	}

	@PostMapping("/availability/exceptions")
	@ResponseStatus(HttpStatus.CREATED)
	MyProviderAvailabilityResponse createMyAvailabilityException(@Valid @RequestBody AvailabilityExceptionInput body) {
		UUID account = account();
		return MyProviderAvailabilityResponse.from(
				this.self.addException(account, body.lockVersion(), body.date(), body.kind(), body.checkedSlots()));
	}

	@DeleteMapping("/availability/exceptions/{exceptionId}")
	MyProviderAvailabilityResponse deleteMyAvailabilityException(@PathVariable UUID exceptionId,
			@RequestParam long lockVersion) {
		return MyProviderAvailabilityResponse.from(this.self.removeException(account(), exceptionId, lockVersion));
	}

	// Leave

	@GetMapping("/leave-requests")
	MyLeaveRequestPageResponse listMyLeaveRequests(@RequestParam(required = false) @Nullable Integer limit,
			@RequestParam(required = false) @Nullable String cursor) {
		UUID account = account();
		return MyLeaveRequestPageResponse
			.from(this.self.leaveRequests(account, cursor, AdminProviderController.limit(limit)));
	}

	@PostMapping("/leave-requests")
	@ResponseStatus(HttpStatus.CREATED)
	MyLeaveRequestResponse createMyLeaveRequest(@Valid @RequestBody LeaveRequestInput body) {
		return MyLeaveRequestResponse
			.from(this.self.requestLeave(account(), body.startsOn(), body.endsOn(), body.note()));
	}

	@PostMapping("/leave-requests/{leaveRequestId}/cancellation")
	MyLeaveRequestResponse cancelMyLeaveRequest(@PathVariable UUID leaveRequestId,
			@Valid @RequestBody LockVersionInput body) {
		return MyLeaveRequestResponse.from(this.self.cancelLeave(account(), leaveRequestId, body.lockVersion()));
	}

}
