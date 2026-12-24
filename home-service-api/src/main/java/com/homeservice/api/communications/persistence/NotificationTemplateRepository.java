package com.homeservice.api.communications.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.homeservice.api.communications.NotificationChannel;

/** The current market's notification templates. */
public interface NotificationTemplateRepository extends JpaRepository<NotificationTemplateEntity, UUID> {

	/**
	 * The current version of a template: the highest version of the type, channel and language
	 * already in effect at {@code at}.
	 */
	@Query("""
			select t from NotificationTemplateEntity t
			where t.notificationType = :notificationType and t.channel = :channel and t.languageCode = :languageCode
			  and t.effectiveFrom <= :at
			order by t.templateVersion desc
			limit 1""")
	Optional<NotificationTemplateEntity> findCurrent(String notificationType, NotificationChannel channel,
			String languageCode, Instant at);

	/** The channels the type has a template in effect on, in any language. */
	@Query("""
			select distinct t.channel from NotificationTemplateEntity t
			where t.notificationType = :notificationType and t.effectiveFrom <= :at""")
	List<NotificationChannel> findChannelsInEffect(String notificationType, Instant at);

	/** The highest version of a type, channel and language, in effect or not. */
	@Query("""
			select max(t.templateVersion) from NotificationTemplateEntity t
			where t.notificationType = :notificationType and t.channel = :channel and t.languageCode = :languageCode""")
	Optional<Integer> findLatestVersion(String notificationType, NotificationChannel channel, String languageCode);

	List<NotificationTemplateEntity> findByNotificationTypeOrderByChannelAscLanguageCodeAscTemplateVersionAsc(
			String notificationType);

}
