/**
 * <b>Notifications and communications</b> module.
 * <p>
 * Templates, channel adapters, reminders, in-app messaging, contact logging and follow-up
 * tasks (Design §15.2, §11). Today it holds the notifications core (P0.14): versioned templates per
 * notification type, channel, language and market; one adapter per channel (fakes for now);
 * idempotent dispatch with a delivery log; and customer channel preferences with the minimum-channel
 * policy for critical notices.
 * <p>
 * <b>Sending a notification.</b> A module calls {@link com.homeservice.api.communications.NotificationService#dispatch}
 * in its own transaction, usually in the {@code @ApplicationModuleListener} of its domain event,
 * with the event's ID as the {@link com.homeservice.api.communications.NotificationRequest#sourceEventId()
 * source event}:
 * <pre>{@code
 * @ApplicationModuleListener
 * void on(VisitCancelled event) {
 *     notifications.dispatch(NotificationRequest.of(event.eventId(), "scheduling.visit-cancelled",
 *             Recipient.customer(event.customerId()))
 *         .withArgument("visitDate", TemplateArgument.date(event.visitDate())));
 * }
 * }</pre>
 * Dispatch is idempotent: the same source event, notification type and recipient give one
 * notification, so a redelivered event sends nothing new. Dispatch only writes: it renders the
 * templates and commits one delivery per channel as {@code PENDING}. The outside call to the channel
 * adapter happens after commit, with the delivery's ID as the provider's idempotency key, and a
 * delivery that has been attempted is never sent again blindly (see
 * {@link com.homeservice.api.communications.DeliveryStatus}).
 * <p>
 * <b>Published API</b>, the only types other modules may use: the types in this package, namely
 * {@link com.homeservice.api.communications.NotificationService} (dispatch and the delivery log),
 * {@link com.homeservice.api.communications.NotificationTemplateService} (versioned templates),
 * {@link com.homeservice.api.communications.NotificationPreferenceService} (customer channel
 * preferences), their request and view records, exceptions, and the
 * {@link com.homeservice.api.communications.RecipientDirectory} port, which the module that owns
 * contact details implements.
 * <p>
 * <b>Internal</b>: {@code communications.persistence} (entities and repositories),
 * {@code communications.delivery} (the delivery state machine, sending and retries),
 * {@code communications.channel} (channel adapters), {@code communications.template} (rendering),
 * {@code communications.directory} (the fake recipient directory) and {@code communications.config}.
 * There is no HTTP endpoint yet: the preferences endpoint comes contract-first once identity and
 * access (P0.12) gives a customer principal. The boundary test ({@code ModularityTests}) fails the build when
 * another module uses them.
 */
@ApplicationModule(displayName = "Notifications and communications")
@NullMarked
package com.homeservice.api.communications;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
