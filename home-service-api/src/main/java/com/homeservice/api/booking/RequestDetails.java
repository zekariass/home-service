package com.homeservice.api.booking;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.catalogue.ServiceModel;
import com.homeservice.api.scheduling.agreement.ScheduleRule;

/**
 * What a new request says besides its service: everything is optional until submission.
 *
 * @param serviceAddress the address values by field key of the market's address schema
 */
public record RequestDetails(@Nullable String variantCode, @Nullable ServiceModel model, @Nullable AnswersInput form,
		@Nullable Map<String, String> serviceAddress, @Nullable ScheduleRule preferredSchedule,
		@Nullable Recipient recipient, @Nullable String customerNotes) {

	public static final RequestDetails NONE = new RequestDetails(null, null, null, null, null, null, null);

	public RequestDetails {
		serviceAddress = (serviceAddress != null) ? Collections.unmodifiableMap(new LinkedHashMap<>(serviceAddress))
				: null;
	}

	/** Without the details, which can be personal data. */
	@Override
	public String toString() {
		return "RequestDetails[variantCode=" + this.variantCode + ", model=" + this.model + "]";
	}

}
