package com.homeservice.api.communications.persistence;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

import com.homeservice.api.communications.FollowUpTaskStatus;

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;

/**
 * The follow-up task list (communications.yaml {@code listAdminFollowUpTasks}): JPQL, so restricted
 * to the current market like every repository query, with only the filters given. Earliest
 * {@code dueAt} first, then ID.
 */
@Repository
public class FollowUpTaskQueries {

	private final EntityManager entityManager;

	FollowUpTaskQueries(EntityManager entityManager) {
		this.entityManager = entityManager;
	}

	/**
	 * A page of tasks.
	 * @param statuses the statuses to list (at least one)
	 * @param overdueAt when not null, only OPEN tasks due before this instant
	 * @param afterDueAt with {@code afterId}, the position after which the page starts
	 */
	public List<FollowUpTaskEntity> page(@Nullable UUID ownerId, @Nullable String recordType, @Nullable UUID recordId,
			Collection<FollowUpTaskStatus> statuses, @Nullable Instant overdueAt, @Nullable Instant afterDueAt,
			@Nullable UUID afterId, int limit) {
		StringBuilder jpql = new StringBuilder("select t from FollowUpTaskEntity t where t.status in :statuses");
		if (ownerId != null) {
			jpql.append(" and t.ownerId = :ownerId");
		}
		if (recordType != null && recordId != null) {
			jpql.append(" and t.recordType = :recordType and t.recordId = :recordId");
		}
		if (overdueAt != null) {
			jpql.append(" and t.status = :open and t.dueAt < :overdueAt");
		}
		if (afterDueAt != null && afterId != null) {
			jpql.append(" and (t.dueAt > :afterDueAt or (t.dueAt = :afterDueAt and t.id > :afterId))");
		}
		jpql.append(" order by t.dueAt, t.id");
		TypedQuery<FollowUpTaskEntity> query = this.entityManager.createQuery(jpql.toString(), FollowUpTaskEntity.class)
			.setParameter("statuses", statuses)
			.setMaxResults(limit);
		if (ownerId != null) {
			query.setParameter("ownerId", ownerId);
		}
		if (recordType != null && recordId != null) {
			query.setParameter("recordType", recordType).setParameter("recordId", recordId);
		}
		if (overdueAt != null) {
			query.setParameter("open", FollowUpTaskStatus.OPEN).setParameter("overdueAt", overdueAt);
		}
		if (afterDueAt != null && afterId != null) {
			query.setParameter("afterDueAt", afterDueAt).setParameter("afterId", afterId);
		}
		return query.getResultList();
	}

}
