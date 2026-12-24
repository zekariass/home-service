package com.homeservice.api.communications;

import java.time.Instant;
import java.util.UUID;

import org.springframework.test.util.ReflectionTestUtils;

import com.homeservice.api.communications.persistence.NotificationDeliveryEntity;
import com.homeservice.api.communications.persistence.NotificationEntity;
import com.homeservice.api.communications.persistence.NotificationTemplateEntity;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.persistence.BaseEntity;

/**
 * Entities for unit tests, with the IDs and timestamps Hibernate would assign on insert. Fake data
 * only: recipients are random IDs, texts are obviously illustrative.
 */
public final class TestEntities {

	/** The seeded Ethiopia market (markets module migrations). */
	public static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	/** The seeded Uganda market. */
	public static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	private TestEntities() {
	}

	/** Gives an entity the ID and creation time it would get when saved. */
	public static <T extends BaseEntity> T persisted(T entity, Instant at) {
		if (entity.getId() == null) {
			ReflectionTestUtils.setField(entity, BaseEntity.class, "id", UuidV7.next(), UUID.class);
		}
		ReflectionTestUtils.setField(entity, BaseEntity.class, "createdAt", at, Instant.class);
		ReflectionTestUtils.setField(entity, BaseEntity.class, "updatedAt", at, Instant.class);
		return entity;
	}

	public static NotificationTemplateEntity template(String type, NotificationChannel channel, String language,
			int version, String body, Instant effectiveFrom) {
		return persisted(new NotificationTemplateEntity(type, channel, language, version,
				(channel == NotificationChannel.SMS) ? null : "Illustrative subject", body, false, effectiveFrom),
				effectiveFrom);
	}

	public static NotificationEntity notification(Recipient recipient, String type, Instant at) {
		return persisted(new NotificationEntity(UuidV7.next(), type, recipient.type(), recipient.id(), false, "en"), at);
	}

	public static NotificationDeliveryEntity delivery(NotificationEntity notification, NotificationChannel channel,
			Instant at) {
		NotificationTemplateEntity template = template(notification.getNotificationType(), channel, "en", 1,
				"Illustrative text", at);
		return persisted(new NotificationDeliveryEntity(notification, channel, template,
				(channel == NotificationChannel.SMS) ? null : "Illustrative subject", "Illustrative text"), at);
	}

}
