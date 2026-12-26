package com.homeservice.api.assignment;

import java.time.Instant;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * The provider's answer as staff record it ({@code recordAdminAssignmentResponse}).
 * @param lockVersion the assignment's lockVersion the caller read
 * @param respondedAt when the provider answered (for NO_RESPONSE, when staff last tried)
 * @param declineReasonCode only with DECLINED
 * @param note an internal staff note, kept on the assignment only
 */
public record AssignmentAnswer(long lockVersion, RecordedResponse response, ResponseChannel channel,
		Instant respondedAt, @Nullable JobDeclineReasonCode declineReasonCode, @Nullable String note) {

	public AssignmentAnswer {
		Objects.requireNonNull(response, "response");
		Objects.requireNonNull(channel, "channel");
		Objects.requireNonNull(respondedAt, "respondedAt");
		if (channel == ResponseChannel.APP) {
			throw new IllegalArgumentException("Staff record PHONE, SMS or IN_PERSON answers");
		}
		if (declineReasonCode != null && response != RecordedResponse.DECLINED) {
			throw new IllegalArgumentException("A decline reason is given with DECLINED only");
		}
	}

}
