package com.homeservice.api.booking;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.catalogue.ServiceModel;
import com.homeservice.api.scheduling.agreement.ScheduleRule;

/**
 * Changes of a request: a field that is {@code null} is unchanged. The recipient and the notes can
 * also be removed, with a {@link Replacement} of {@code null}.
 *
 * @param lockVersion the request's version the caller read
 */
public record RequestChanges(long lockVersion, @Nullable String variantCode, @Nullable ServiceModel model,
		@Nullable AnswersChange form, @Nullable Map<String, String> serviceAddress,
		@Nullable ScheduleRule preferredSchedule, @Nullable Replacement<Recipient> recipient,
		@Nullable Replacement<String> customerNotes) {

	public RequestChanges {
		serviceAddress = (serviceAddress != null) ? Collections.unmodifiableMap(new LinkedHashMap<>(serviceAddress))
				: null;
	}

	/** A new value for a field that can be removed: {@code null} removes it. */
	public record Replacement<T>(@Nullable T value) {

		/** Without the value, which can be personal data. */
		@Override
		public String toString() {
			return "Replacement[" + ((this.value == null) ? "remove" : "set") + "]";
		}

	}

	/** Without the details, which can be personal data. */
	@Override
	public String toString() {
		return "RequestChanges[lockVersion=" + this.lockVersion + "]";
	}

}
