/**
 * The durable work queue behind timers and the webhook inbox (Design §15.8): rows in PostgreSQL,
 * claimed by workers with {@code SELECT ... FOR UPDATE SKIP LOCKED} and a lease, processed in the
 * same transaction that marks them done, retried with backoff and marked dead after a configured
 * number of failed attempts.
 * <p>
 * Internal to the shared module: other modules use {@code shared.timers} and
 * {@code shared.inbox}, never this package.
 */
@NullMarked
package com.homeservice.api.shared.work;

import org.jspecify.annotations.NullMarked;
