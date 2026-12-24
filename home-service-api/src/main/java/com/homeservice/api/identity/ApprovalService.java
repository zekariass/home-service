package com.homeservice.api.identity;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.identity.persistence.ApprovalRequestEntity;
import com.homeservice.api.identity.persistence.ApprovalRequestRepository;
import com.homeservice.api.shared.market.MarketScope;

/**
 * The maker-checker primitive (Design §9.2): a high-impact action requested by one staff user (the
 * maker) is carried out only after a second staff user (the checker) approves it.
 * <p>
 * The requesting module decides which of its actions need approval, and above which thresholds;
 * this service does not know any. It records the request with the permission a checker must hold.
 * The module then reads the decision with {@link #get} before it carries out the action. The rules:
 * <ul>
 * <li>The checker holds the request's permission in the request's market.</li>
 * <li>The checker is never the maker, whatever permissions the maker holds. The database enforces
 * this too.</li>
 * <li>A request is decided once.</li>
 * </ul>
 * Every method works in the caller's {@link MarketScope} and needs a signed-in staff user.
 */
@Service
public class ApprovalService {

	private final ApprovalRequestRepository approvals;

	private final MarketPermissions permissions;

	private final Clock clock;

	ApprovalService(ApprovalRequestRepository approvals, MarketPermissions permissions, Clock clock) {
		this.approvals = approvals;
		this.permissions = permissions;
		this.clock = clock;
	}

	/**
	 * Records a request for approval, with the signed-in staff user as its maker. The maker is an
	 * active staff user with a role in the current market; the requesting module checks beforehand
	 * that the maker may request the action.
	 * @throws AuthenticationRequiredException (401) if no one is signed in
	 * @throws AccessNotPermittedException (403) if the signed-in user is not an active staff user
	 * with a role in the current market
	 */
	@Transactional
	public ApprovalView request(NewApprovalRequest request) {
		MarketScope.require();
		AuthenticatedUser maker = CurrentUser.requireStaff();
		if (!permissions.holdsAnyRole()) {
			throw new AccessNotPermittedException();
		}
		ApprovalRequestEntity entity = approvals.save(new ApprovalRequestEntity(request.action(), request.subjectType(),
				request.subjectId(), request.summary(), request.requiredPermission().code(), maker.id()));
		return view(entity);
	}

	/**
	 * Records the signed-in staff user's decision.
	 * @throws ApprovalNotFoundException (404) if there is no such request in the current market
	 * @throws MarketPermissionDeniedException (403) if the checker does not hold the request's
	 * permission in the current market
	 * @throws MakerCannotDecideException (403) if the checker is the maker
	 * @throws ApprovalAlreadyDecidedException (409) if the request is no longer pending
	 */
	@Transactional
	public ApprovalView decide(UUID approvalId, ApprovalDecision decision, @Nullable String reason) {
		MarketScope.require();
		AuthenticatedUser checker = CurrentUser.requireStaff();
		ApprovalRequestEntity entity = approvals.findWithLockById(approvalId)
			.orElseThrow(() -> new ApprovalNotFoundException(approvalId));
		Permission required = Permission.of(entity.getRequiredPermission());
		if (!permissions.has(required)) {
			throw new MarketPermissionDeniedException(required);
		}
		if (entity.getMakerId().equals(checker.id())) {
			throw new MakerCannotDecideException();
		}
		if (!entity.isPending()) {
			throw new ApprovalAlreadyDecidedException();
		}
		entity.decide(decision == ApprovalDecision.APPROVE, checker.id(), reason, clock.instant());
		return view(entity);
	}

	/**
	 * An approval request of the current market, for the requesting module to read its decision.
	 * @throws ApprovalNotFoundException (404) if there is no such request in the current market
	 */
	@Transactional(readOnly = true)
	public ApprovalView get(UUID approvalId) {
		MarketScope.require();
		return approvals.findById(approvalId).map(ApprovalService::view)
			.orElseThrow(() -> new ApprovalNotFoundException(approvalId));
	}

	/**
	 * The pending requests in the current market that the signed-in staff user can decide: they hold
	 * the required permission and are not the maker. Oldest first.
	 * @throws AccessNotPermittedException (403) if the signed-in user is not staff
	 */
	@Transactional(readOnly = true)
	public List<ApprovalView> findDecidableByCurrentUser() {
		MarketScope.require();
		AuthenticatedUser checker = CurrentUser.requireStaff();
		List<String> held = permissions.currentPermissions().stream().map(Permission::code).toList();
		if (held.isEmpty()) {
			return List.of();
		}
		return approvals
			.findByStatusAndRequiredPermissionInAndMakerIdNotOrderByCreatedAt(ApprovalStatus.PENDING, held, checker.id())
			.stream()
			.map(ApprovalService::view)
			.toList();
	}

	private static ApprovalView view(ApprovalRequestEntity entity) {
		return new ApprovalView(Objects.requireNonNull(entity.getId()), entity.getAction(),
				entity.getSubjectType(), entity.getSubjectId(), entity.getSummary(),
				Permission.of(entity.getRequiredPermission()), entity.getStatus(), entity.getMakerId(),
				Objects.requireNonNull(entity.getCreatedAt()), entity.getCheckerId(), entity.getDecidedAt(),
				entity.getDecisionReason());
	}

}
