package com.homeservice.api.training;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.training.persistence.CertificationAwardEntity;
import com.homeservice.api.training.persistence.CertificationAwardRepository;
import com.homeservice.api.training.persistence.ProviderTrainingLocks;

/**
 * Certification awards, for staff in Admin (training.yaml {@code /api/v1/admin/training/certification-awards}):
 * the market's awards, and their revocation. Works in the caller's market scope; the caller has
 * checked the staff permissions.
 */
@Service
public class CertificationAwardService {

	private final CertificationAwardRepository awards;

	private final CertificationAwards engine;

	private final ProviderTrainingLocks locks;

	CertificationAwardService(CertificationAwardRepository awards, CertificationAwards engine,
			ProviderTrainingLocks locks) {
		this.awards = awards;
		this.engine = engine;
		this.locks = locks;
	}

	/**
	 * The market's awards, newest first, filtered by provider, skill, level and statuses (null or
	 * empty: every status).
	 * @throws TrainingInvalidCursorException for a cursor this method did not issue
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException without a current market
	 */
	@Transactional(readOnly = true)
	public CertificationAwardPage list(@Nullable UUID providerId, @Nullable String skillCode,
			@Nullable String levelCode, @Nullable Collection<CertificationAwardStatus> statuses, @Nullable String cursor,
			int limit) {
		MarketScope.require();
		@Nullable Cursor after = Cursor.decode(cursor);
		Collection<CertificationAwardStatus> shown = (statuses == null || statuses.isEmpty())
				? EnumSet.allOf(CertificationAwardStatus.class) : statuses;
		List<CertificationAwardEntity> found = this.awards.findPage(providerId, skillCode, levelCode, shown,
				(after == null) ? null : after.awardedAt(), (after == null) ? null : after.id(),
				PageRequest.of(0, limit + 1));
		List<CertificationAwardEntity> page = found.subList(0, Math.min(limit, found.size()));
		String next = (found.size() > limit) ? Cursor.of(page.getLast()).encode() : null;
		return new CertificationAwardPage(page.stream().map(CertificationAwardService::view).toList(), next);
	}

	/**
	 * Revokes an ACTIVE award (Q7): the provider's level for the skill is lowered to the highest
	 * level of their remaining ACTIVE awards, or to none, never raised, in the same transaction; the
	 * level is not awarded again unless a completion it would rest on is newer than the revocation.
	 * The reason stays on the award.
	 * <p>
	 * OPEN-QUESTION (P1.T0-C, Q1; https://github.com/zekariass/home-service/pull/94): the grounds for
	 * a revocation and who may revoke are not settled. Placeholder: any reason, its own permission,
	 * no maker-checker, audited.
	 * @throws CertificationAwardNotFoundException for an award that is not the market's
	 * @throws TrainingStateConflictException for an award that is not ACTIVE
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException without a current market
	 */
	@Transactional
	public CertificationAwardView revoke(UUID awardId, String reason, Actor staff) {
		MarketScope.require();
		UUID providerId = this.awards.findProviderIdById(awardId)
			.orElseThrow(() -> new CertificationAwardNotFoundException(awardId));
		// Lock order: the provider's training lock, the award, the provider record, the expiry timer.
		this.locks.lock(providerId);
		CertificationAwardEntity award = this.awards.findForUpdate(awardId)
			.orElseThrow(() -> new CertificationAwardNotFoundException(awardId));
		return view(this.engine.revoke(award, staff, reason));
	}

	static CertificationAwardView view(CertificationAwardEntity award) {
		TrainingActorView endedBy = (award.getEndedAt() == null) ? null
				: (award.getEndedByStaffId() != null) ? TrainingActorView.staff(award.getEndedByStaffId())
						: new TrainingActorView(TrainingActorView.Type.SYSTEM, null);
		return new CertificationAwardView(award.id(), award.getProviderId(), award.getSkillCode(), award.getLevelCode(),
				award.getStatus(), award.getAwardedAt(), award.getPathVersion(), CertificationAwards.completionIds(award),
				award.isAppliedToProviderRecord(), award.getExpiresOn(), award.getEndedAt(), endedBy,
				award.getEndReason());
	}

	/** Where a page ends: the last award's time and ID, as {@code <instant>|<uuid>} in Base64 URL. */
	record Cursor(Instant awardedAt, UUID id) {

		static Cursor of(CertificationAwardEntity award) {
			return new Cursor(award.getAwardedAt(), award.id());
		}

		String encode() {
			return Base64.getUrlEncoder()
				.withoutPadding()
				.encodeToString((this.awardedAt + "|" + this.id).getBytes(StandardCharsets.UTF_8));
		}

		static @Nullable Cursor decode(@Nullable String cursor) {
			if (cursor == null || cursor.isBlank()) {
				return null;
			}
			try {
				String text = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
				int bar = text.indexOf('|');
				if (bar < 0) {
					throw new TrainingInvalidCursorException();
				}
				return new Cursor(Instant.parse(text.substring(0, bar)), UUID.fromString(text.substring(bar + 1)));
			}
			catch (IllegalArgumentException | DateTimeParseException ex) {
				throw new TrainingInvalidCursorException();
			}
		}

	}

}
